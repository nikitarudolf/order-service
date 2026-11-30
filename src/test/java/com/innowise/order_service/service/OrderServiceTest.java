package com.innowise.order_service.service;

import com.innowise.order_service.client.UserServiceClient;
import com.innowise.order_service.dto.CreateOrderRequest;
import com.innowise.order_service.dto.OrderItemRequest;
import com.innowise.order_service.dto.OrderResponse;
import com.innowise.order_service.dto.UpdateOrderRequest;
import com.innowise.order_service.dto.UserInfo;
import com.innowise.order_service.entity.Item;
import com.innowise.order_service.entity.Order;
import com.innowise.order_service.entity.OrderItem;
import com.innowise.order_service.entity.OrderStatus;
import com.innowise.order_service.entity.UserSnapshot;
import com.innowise.order_service.exception.InactiveBuyerException;
import com.innowise.order_service.exception.ItemNotFoundException;
import com.innowise.order_service.exception.OrderAccessDeniedException;
import com.innowise.order_service.exception.OrderConflictException;
import com.innowise.order_service.exception.OrderNotFoundException;
import com.innowise.order_service.exception.OrderValidationException;
import com.innowise.order_service.mapper.OrderMapper;
import com.innowise.order_service.repository.ItemRepository;
import com.innowise.order_service.repository.OrderRepository;
import com.innowise.order_service.security.OrderPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final OrderPrincipal CALLER = new OrderPrincipal(7L, false, "test-token");
    private static final OrderPrincipal ADMIN = new OrderPrincipal(9L, true, "admin-token");
    private static final UserInfo USER = new UserInfo(7L, "Alex", "Smith", null, "alex@example.com", true);
    private static final UserInfo INACTIVE_USER = new UserInfo(7L, "Alex", "Smith", null, "alex@example.com", false);
    private static final List<OrderItemRequest> ITEMS = List.of(new OrderItemRequest(1L, 2));

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private ItemRepository itemRepository;

    @Mock
    private UserServiceClient userServiceClient;

    @Mock
    private AuditingHandler auditingHandler;

    private OrderService service;

    @BeforeEach
    void setUp() {
        OrderMapper mapper = Mappers.getMapper(OrderMapper.class);
        OrderWriter orderWriter = new OrderWriter(orderRepository, itemRepository, mapper);
        service = new OrderService(orderRepository, mapper, userServiceClient, orderWriter, auditingHandler);
    }

    @Test
    void createUsesCatalogPriceAndResolvedUser() {
        when(userServiceClient.getByEmail(USER.email(), CALLER.token())).thenReturn(USER);
        when(itemRepository.findAllById(List.of(1L))).thenReturn(List.of(item()));
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.create(new CreateOrderRequest(USER.email(), ITEMS), CALLER);

        assertThat(response.user()).isEqualTo(USER);
        assertThat(response.order().userId()).isEqualTo(USER.id());
        assertThat(response.order().totalPrice()).isEqualByComparingTo("25.00");
        assertThat(response.order().status()).isEqualTo(OrderStatus.NEW);
        assertThat(response.order().items()).singleElement().satisfies(item -> assertThat(item.quantity()).isEqualTo(2));
    }

    @Test
    void createRejectsUnknownItem() {
        when(userServiceClient.getByEmail(USER.email(), CALLER.token())).thenReturn(USER);
        when(itemRepository.findAllById(List.of(1L))).thenReturn(List.of());
        CreateOrderRequest request = new CreateOrderRequest(USER.email(), ITEMS);

        assertThatExceptionOfType(ItemNotFoundException.class)
                .isThrownBy(() -> service.create(request, CALLER))
                .withMessage("Item 1 not found");
        verifyNoInteractions(orderRepository);
    }

    @Test
    void createRejectsAnotherUsersEmailBeforeLoadingItemsOrSaving() {
        UserInfo otherUser = new UserInfo(8L, "Jamie", "Lee", null, "jamie@example.com", true);
        when(userServiceClient.getByEmail(otherUser.email(), CALLER.token())).thenReturn(otherUser);
        CreateOrderRequest request = new CreateOrderRequest(otherUser.email(), ITEMS);

        assertThatExceptionOfType(OrderAccessDeniedException.class)
                .isThrownBy(() -> service.create(request, CALLER))
                .withMessage("Access denied");
        verify(userServiceClient).getByEmail(otherUser.email(), CALLER.token());
        verifyNoInteractions(itemRepository, orderRepository);
    }

    @Test
    void createAcceptsTotalBelowLimitAndRejectsTotalAtLimitWithoutSaving() {
        Item bulkItem = item(1L, "99999999.99");
        List<OrderItemRequest> items = List.of(new OrderItemRequest(1L, 100), new OrderItemRequest(2L, 1));
        CreateOrderRequest request = new CreateOrderRequest(USER.email(), items);
        when(userServiceClient.getByEmail(USER.email(), CALLER.token())).thenReturn(USER);
        when(itemRepository.findAllById(List.of(1L, 2L)))
                .thenReturn(List.of(bulkItem, item(2L, "0.99")))
                .thenReturn(List.of(bulkItem, item(2L, "1.00")));
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.create(request, CALLER).order().totalPrice()).isEqualByComparingTo("9999999999.99");
        assertThatExceptionOfType(OrderValidationException.class)
                .isThrownBy(() -> service.create(request, CALLER))
                .withMessage("Order total is too large");

        verify(orderRepository).saveAndFlush(any(Order.class));
        verifyNoMoreInteractions(orderRepository);
    }

    @Test
    void createRejectsInactiveBuyerWhenCalledByOwner() {
        when(userServiceClient.getByEmail(INACTIVE_USER.email(), CALLER.token())).thenReturn(INACTIVE_USER);
        CreateOrderRequest request = new CreateOrderRequest(INACTIVE_USER.email(), ITEMS);

        assertThatExceptionOfType(InactiveBuyerException.class)
                .isThrownBy(() -> service.create(request, CALLER));
        verifyNoInteractions(itemRepository, orderRepository);
    }

    @Test
    void createRejectsInactiveBuyerWhenCalledByAdmin() {
        when(userServiceClient.getByEmail(INACTIVE_USER.email(), ADMIN.token())).thenReturn(INACTIVE_USER);
        CreateOrderRequest request = new CreateOrderRequest(INACTIVE_USER.email(), ITEMS);

        assertThatExceptionOfType(InactiveBuyerException.class)
                .isThrownBy(() -> service.create(request, ADMIN));
        verifyNoInteractions(itemRepository, orderRepository);
    }

    @Test
    void getByIdReturnsSavedSnapshot() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order()));

        assertThat(service.getById(1L, CALLER).user()).isEqualTo(USER);
        verifyNoInteractions(userServiceClient);
    }

    @Test
    void getByIdReturnsSameNotFoundForAnotherUsersOrderAndMissingOrder() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order())).thenReturn(Optional.empty());
        OrderPrincipal stranger = new OrderPrincipal(8L, false, "other-token");

        assertThatExceptionOfType(OrderNotFoundException.class)
                .isThrownBy(() -> service.getById(1L, stranger))
                .withMessage("Order 1 not found");
        assertThatExceptionOfType(OrderNotFoundException.class)
                .isThrownBy(() -> service.getById(1L, stranger))
                .withMessage("Order 1 not found");
        verifyNoInteractions(userServiceClient);
    }

    @Test
    void getAllReturnsEachOrdersSnapshotForTheSameBuyer() {
        UserInfo olderUser = new UserInfo(USER.id(), "Alex", "Jones", null, "old@example.com", false);
        PageRequest pageable = PageRequest.of(0, 5);
        when(orderRepository.findAll(ArgumentMatchers.<Specification<Order>>any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(order(olderUser), order()), pageable, 2));

        assertThat(service.getAll(null, null, Set.of(OrderStatus.NEW), pageable, CALLER).getContent())
                .extracting(OrderResponse::user)
                .containsExactly(olderUser, USER);
        verifyNoInteractions(userServiceClient);
    }

    @Test
    void getAllRejectsInvertedDateRange() {
        LocalDate from = LocalDate.of(2026, 2, 2);
        LocalDate to = from.minusDays(1);
        PageRequest pageable = PageRequest.of(0, 5);

        assertThatExceptionOfType(OrderValidationException.class)
                .isThrownBy(() -> service.getAll(from, to, null, pageable, CALLER))
                .withMessage("createdFrom must be on or before createdTo");
        verifyNoInteractions(orderRepository);
    }

    @Test
    void getByUserIdReturnsPageWithSnapshot() {
        PageRequest pageable = PageRequest.of(0, 5);
        when(orderRepository.findAll(ArgumentMatchers.<Specification<Order>>any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(order()), pageable, 1));

        assertThat(service.getByUserId(USER.id(), pageable, CALLER).getContent()).singleElement()
                .satisfies(response -> assertThat(response.user()).isEqualTo(USER));
        verifyNoInteractions(userServiceClient);
    }

    @Test
    void updateStatusOnlyKeepsItemsAndTotal() {
        Order order = order();
        OrderItem line = new OrderItem();
        line.setId(10L);
        line.setItem(item());
        line.setQuantity(2);
        order.updateItems(List.of(line));
        order.setTotalPrice(new BigDecimal("25.00"));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        var response = service.update(1L, new UpdateOrderRequest(OrderStatus.CANCELLED, null), CALLER);

        assertThat(response.order().status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(response.order().totalPrice()).isEqualByComparingTo("25.00");
        assertThat(response.order().items()).singleElement().satisfies(item -> assertThat(item.id()).isEqualTo(10L));
        assertThat(response.user()).isEqualTo(USER);
        verifyNoInteractions(itemRepository, userServiceClient);
        verify(auditingHandler).markModified(order);
        verify(orderRepository).flush();
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "NEW, PAID, true",
            "PAID, SHIPPED, true",
            "SHIPPED, DELIVERED, true",
            "DELIVERED, CANCELLED, false",
            "CANCELLED, PAID, false"
    })
    void updateEnforcesAdminStatusTransitions(OrderStatus current, OrderStatus target, boolean allowed) {
        Order order = order();
        order.setStatus(current);
        Item catalogItem = item();
        OrderItem line = new OrderItem();
        line.setItem(catalogItem);
        line.setQuantity(1);
        line.setUnitPrice(catalogItem.getPrice());
        order.updateItems(List.of(line));
        order.setTotalPrice(catalogItem.getPrice());
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
        if (current == OrderStatus.NEW) {
            when(itemRepository.findAllById(List.of(catalogItem.getId()))).thenReturn(List.of(catalogItem));
        }
        UpdateOrderRequest request = new UpdateOrderRequest(target, null);

        if (allowed) {
            assertThat(service.update(1L, request, ADMIN).order().status()).isEqualTo(target);
            assertThat(order.getStatus()).isEqualTo(target);
            verify(orderRepository).flush();
        } else {
            assertThatExceptionOfType(OrderConflictException.class)
                    .isThrownBy(() -> service.update(1L, request, ADMIN))
                    .withMessage("Invalid order status transition");
            assertThat(order.getStatus()).isEqualTo(current);
            verify(orderRepository).findByIdForUpdate(1L);
            verifyNoMoreInteractions(orderRepository);
            verifyNoInteractions(auditingHandler);
        }
    }

    @Test
    void updateItemsKeepsExistingLineAndLeavesStatusUnchanged() {
        Order order = order();
        OrderItem line = new OrderItem();
        line.setId(10L);
        line.setItem(item());
        line.setQuantity(1);
        order.updateItems(List.of(line));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
        when(itemRepository.findAllById(List.of(1L))).thenReturn(List.of(item()));

        var response = service.update(1L, new UpdateOrderRequest(null, ITEMS), CALLER);

        assertThat(response.order().status()).isEqualTo(OrderStatus.NEW);
        assertThat(response.order().totalPrice()).isEqualByComparingTo("25.00");
        assertThat(response.order().items()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(10L);
            assertThat(item.quantity()).isEqualTo(2);
        });
        verifyNoInteractions(userServiceClient);
    }

    @Test
    void updateReturnsSameNotFoundForAnotherUsersOrderAndMissingOrder() {
        Order order = order();
        order.setTotalPrice(new BigDecimal("12.50"));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order)).thenReturn(Optional.empty());
        OrderPrincipal stranger = new OrderPrincipal(8L, false, "other-token");
        UpdateOrderRequest request = new UpdateOrderRequest(OrderStatus.CANCELLED, ITEMS);

        assertThatExceptionOfType(OrderNotFoundException.class)
                .isThrownBy(() -> service.update(1L, request, stranger))
                .withMessage("Order 1 not found");
        assertThatExceptionOfType(OrderNotFoundException.class)
                .isThrownBy(() -> service.update(1L, request, stranger))
                .withMessage("Order 1 not found");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.NEW);
        assertThat(order.getTotalPrice()).isEqualByComparingTo("12.50");
        assertThat(order.getItems()).isEmpty();
        verify(orderRepository, times(2)).findByIdForUpdate(1L);
        verifyNoMoreInteractions(orderRepository);
        verifyNoInteractions(itemRepository, auditingHandler);
    }

    @Test
    void rejectsItemsWhenStatusTransitionIsForbiddenForOwner() {
        Order order = order();
        order.setTotalPrice(new BigDecimal("12.50"));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
        UpdateOrderRequest request = new UpdateOrderRequest(OrderStatus.PAID, ITEMS);

        assertThatExceptionOfType(OrderAccessDeniedException.class)
                .isThrownBy(() -> service.update(1L, request, CALLER))
                .withMessage("Only an administrator can advance an order");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.NEW);
        assertThat(order.getTotalPrice()).isEqualByComparingTo("12.50");
        assertThat(order.getItems()).isEmpty();
        verifyNoInteractions(itemRepository, userServiceClient, auditingHandler);
    }

    @Test
    void deleteMarksOrderDeletedWithoutCallingUserService() {
        Order order = order();
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        service.delete(1L, ADMIN);

        assertThat(order.isDeleted()).isTrue();
        verifyNoInteractions(userServiceClient);
    }

    @Test
    void deleteRejectsOwnerBeforeLookingUpOrder() {
        assertThatExceptionOfType(OrderAccessDeniedException.class)
                .isThrownBy(() -> service.delete(1L, CALLER))
                .withMessage("Only an administrator can delete an order");
        verifyNoInteractions(orderRepository, userServiceClient);
    }

    @Test
    void deleteRejectsMissingOrder() {
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());

        assertThatExceptionOfType(OrderNotFoundException.class)
                .isThrownBy(() -> service.delete(1L, ADMIN))
                .withMessage("Order 1 not found");
    }

    private Item item() {
        return item(1L, "12.50");
    }

    private Item item(long id, String price) {
        Item item = new Item();
        ReflectionTestUtils.setField(item, "id", id);
        ReflectionTestUtils.setField(item, "price", new BigDecimal(price));
        return item;
    }

    private Order order() {
        return order(USER);
    }

    private Order order(UserInfo user) {
        return new Order(user.id(), new UserSnapshot(user.name(), user.surname(), user.birthDate(),
                user.email(), user.active()));
    }
}
