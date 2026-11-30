package com.innowise.order_service.service;

import com.innowise.order_service.client.UserServiceClient;
import com.innowise.order_service.dto.CreateOrderRequest;
import com.innowise.order_service.dto.OrderItemRequest;
import com.innowise.order_service.dto.OrderResponse;
import com.innowise.order_service.dto.UpdateOrderRequest;
import com.innowise.order_service.dto.UserInfo;
import com.innowise.order_service.entity.Order;
import com.innowise.order_service.entity.OrderStatus;
import com.innowise.order_service.exception.InactiveBuyerException;
import com.innowise.order_service.exception.OrderAccessDeniedException;
import com.innowise.order_service.exception.OrderConflictException;
import com.innowise.order_service.exception.OrderNotFoundException;
import com.innowise.order_service.exception.OrderValidationException;
import com.innowise.order_service.mapper.OrderMapper;
import com.innowise.order_service.repository.OrderRepository;
import com.innowise.order_service.repository.specification.OrderSpecifications;
import com.innowise.order_service.security.OrderPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrderService {

    private static final Set<String> SORT_FIELDS =
            Set.of("id", "userId", "status", "totalPrice", "createdAt", "updatedAt");

    private final OrderRepository orderRepository;
    private final OrderMapper orderMapper;
    private final UserServiceClient userServiceClient;
    private final OrderWriter orderWriter;
    private final AuditingHandler auditingHandler;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public OrderResponse create(CreateOrderRequest request, OrderPrincipal caller) {
        UserInfo user = userServiceClient.getByEmail(request.email(), caller.token());
        requireAccess(user.id(), caller);
        if (!user.active()) {
            throw new InactiveBuyerException();
        }

        return orderWriter.create(user, request.items());
    }

    public OrderResponse getById(Long id, OrderPrincipal caller) {
        Order order = orderRepository.findById(id)
                .filter(found -> hasAccess(found.getUserId(), caller))
                .orElseThrow(() -> new OrderNotFoundException(id));
        return orderMapper.toResponse(order);
    }

    public Page<OrderResponse> getAll(LocalDate from, LocalDate to, Set<OrderStatus> statuses,
                                      Pageable pageable, OrderPrincipal caller) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new OrderValidationException("createdFrom must be on or before createdTo");
        }
        Long userId = caller.admin() ? null : caller.userId();
        Specification<Order> specification = Specification.allOf(
                OrderSpecifications.hasUserId(userId),
                OrderSpecifications.createdFrom(from),
                OrderSpecifications.createdThrough(to),
                OrderSpecifications.hasStatuses(statuses));
        return findOrders(specification, pageable);
    }

    public Page<OrderResponse> getByUserId(Long userId, Pageable pageable, OrderPrincipal caller) {
        requireAccess(userId, caller);
        return findOrders(OrderSpecifications.hasUserId(userId), pageable);
    }

    @Transactional
    public OrderResponse update(Long id, UpdateOrderRequest request, OrderPrincipal caller) {
        OrderStatus status = request.status();
        List<OrderItemRequest> items = request.items();
        if (status == null && items == null) {
            throw new OrderValidationException("Provide status or items");
        }

        Order order = findForUpdate(id, caller);
        validateUpdate(order.getStatus(), status, items != null, caller);
        if (items != null) {
            orderWriter.setItems(order, items);
        } else if (status == OrderStatus.PAID) {
            orderWriter.refreshPrices(order);
        }
        if (status != null) {
            order.setStatus(status);
        }
        auditingHandler.markModified(order);
        orderRepository.flush();
        return orderMapper.toResponse(order);
    }

    @Transactional
    public void delete(Long id, OrderPrincipal caller) {
        if (!caller.admin()) {
            throw new OrderAccessDeniedException("Only an administrator can delete an order");
        }
        findForUpdate(id, caller).markDeleted();
    }

    private Order findForUpdate(Long id, OrderPrincipal caller) {
        return orderRepository.findByIdForUpdate(id)
                .filter(found -> hasAccess(found.getUserId(), caller))
                .orElseThrow(() -> new OrderNotFoundException(id));
    }

    private Page<OrderResponse> findOrders(Specification<Order> specification, Pageable pageable) {
        for (Sort.Order sort : pageable.getSort()) {
            if (!SORT_FIELDS.contains(sort.getProperty())) {
                throw new OrderValidationException("Unsupported sort field: " + sort.getProperty());
            }
        }
        return orderRepository.findAll(specification, pageable).map(orderMapper::toResponse);
    }

    private void validateUpdate(OrderStatus current, OrderStatus target, boolean changesItems, OrderPrincipal caller) {
        if (target != null && target != OrderStatus.CANCELLED && !caller.admin()) {
            throw new OrderAccessDeniedException("Only an administrator can advance an order");
        }
        if (changesItems && current != OrderStatus.NEW) {
            throw new OrderConflictException("Items can only be edited on a new order");
        }
        if (target == null) {
            return;
        }
        boolean allowed = switch (current) {
            case NEW -> target == OrderStatus.PAID || target == OrderStatus.CANCELLED;
            case PAID -> target == OrderStatus.SHIPPED;
            case SHIPPED -> target == OrderStatus.DELIVERED;
            case DELIVERED, CANCELLED -> false;
        };
        if (!allowed) {
            throw new OrderConflictException("Invalid order status transition");
        }
    }

    private void requireAccess(Long userId, OrderPrincipal caller) {
        if (!hasAccess(userId, caller)) {
            throw new OrderAccessDeniedException("Access denied");
        }
    }

    private boolean hasAccess(Long userId, OrderPrincipal caller) {
        return caller.admin() || caller.userId().equals(userId);
    }
}
