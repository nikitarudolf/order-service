package com.innowise.order_service.service;

import com.innowise.order_service.entity.Order;
import com.innowise.order_service.entity.OrderStatus;
import com.innowise.order_service.event.CreatePaymentEvent;
import com.innowise.order_service.exception.OrderConflictException;
import com.innowise.order_service.repository.OrderRepository;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderPaymentService {

    private final OrderRepository orders;
    private final Validator validator;

    @Transactional
    public void applyResult(CreatePaymentEvent event) {
        if (event == null || !validator.validate(event).isEmpty()) {
            throw new IllegalArgumentException("Invalid CREATE_PAYMENT event");
        }
        Order order = orders.findIncludingDeletedByIdForUpdate(event.orderId())
                .orElseThrow(() -> conflict(event, "Order does not exist"));
        if (!order.getUserId().equals(event.userId())
                || order.getTotalPrice().compareTo(event.paymentAmount()) != 0
                || order.getPaymentRevision() != event.orderRevision()) {
            throw conflict(event, "Order owner, amount or revision differs from the payment");
        }
        boolean successful = "SUCCESS".equals(event.status());
        if (order.getAcceptedPaymentId() != null) {
            if (!successful || order.getAcceptedPaymentId().equals(event.paymentId())) {
                return;
            }
            throw conflict(event, "Order already accepted another payment");
        }
        if (order.isDeleted() || order.getStatus() != OrderStatus.NEW) {
            throw conflict(event, "Order is no longer payable");
        }
        if (successful) {
            order.acceptPayment(event.paymentId());
        }
    }

    private OrderConflictException conflict(CreatePaymentEvent event, String reason) {
        return new OrderConflictException("CREATE_PAYMENT " + event.eventId() + " for order " + event.orderId()
                + " and payment " + event.paymentId() + ": " + reason);
    }
}
