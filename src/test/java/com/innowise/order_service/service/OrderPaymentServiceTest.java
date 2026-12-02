package com.innowise.order_service.service;

import com.innowise.order_service.entity.Order;
import com.innowise.order_service.entity.OrderStatus;
import com.innowise.order_service.event.CreatePaymentEvent;
import com.innowise.order_service.exception.OrderConflictException;
import com.innowise.order_service.repository.OrderRepository;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderPaymentServiceTest {

    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
    private static final BigDecimal AMOUNT = new BigDecimal("12.50");

    @Mock
    private OrderRepository orders;

    private OrderPaymentService service;
    private Order order;

    @BeforeEach
    void setUp() {
        service = new OrderPaymentService(orders, VALIDATORS.getValidator());
        order = new Order(7L, null);
        order.setTotalPrice(AMOUNT);
    }

    @AfterAll
    static void closeValidation() {
        VALIDATORS.close();
    }

    @Test
    void appliesSuccessOnceAndIgnoresLaterFailure() {
        givenOrder();
        CreatePaymentEvent success = event("SUCCESS", 7L, AMOUNT, 0L);
        service.applyResult(event("FAILED", 7L, AMOUNT, 0L));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.NEW);

        service.applyResult(success);
        order.setStatus(OrderStatus.SHIPPED);
        service.applyResult(success);
        service.applyResult(event("FAILED", 7L, AMOUNT, 0L));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.SHIPPED);
        assertThat(order.getAcceptedPaymentId()).isEqualTo(success.paymentId());

        assertThatThrownBy(() -> service.applyResult(event("SUCCESS", 7L, AMOUNT, 0L)))
                .isInstanceOf(OrderConflictException.class).hasMessageContaining("another payment");
    }

    @ParameterizedTest
    @CsvSource({"8,12.50,0", "7,12.51,0", "7,12.50,1"})
    void rejectsAnotherOwnerAmountOrRevision(Long userId, BigDecimal amount, Long revision) {
        givenOrder();
        assertThatThrownBy(() -> service.applyResult(event("SUCCESS", userId, amount, revision)))
                .isInstanceOf(OrderConflictException.class).hasMessageContaining("differs");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.NEW);
    }

    @Test
    void rejectsMissingCancelledAndDeletedOrders() {
        CreatePaymentEvent success = event("SUCCESS", 7L, AMOUNT, 0L);
        assertThatThrownBy(() -> service.applyResult(success))
                .isInstanceOf(OrderConflictException.class).hasMessageContaining("does not exist");
        givenOrder();
        order.setStatus(OrderStatus.CANCELLED);
        assertThatThrownBy(() -> service.applyResult(success))
                .isInstanceOf(OrderConflictException.class).hasMessageContaining("no longer payable");
        order.setStatus(OrderStatus.NEW);
        order.markDeleted();
        assertThatThrownBy(() -> service.applyResult(success))
                .isInstanceOf(OrderConflictException.class).hasMessageContaining("no longer payable");
    }

    @Test
    void rejectsInvalidContractBeforeLoadingTheOrder() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> service.applyResult(event("UNKNOWN", 7L, AMOUNT, 0L)));
        verifyNoInteractions(orders);
    }

    private void givenOrder() {
        when(orders.findIncludingDeletedByIdForUpdate(42L)).thenReturn(Optional.of(order));
    }

    private CreatePaymentEvent event(String status, Long userId, BigDecimal amount, Long revision) {
        return new CreatePaymentEvent(UUID.randomUUID(), "CREATE_PAYMENT", UUID.randomUUID().toString(), 42L,
                userId, status, amount, revision, Instant.now(), 1);
    }
}
