package com.innowise.order_service.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.innowise.order_service.service.OrderPaymentService;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CreatePaymentConsumer {

    private final ObjectMapper objectMapper;
    private final OrderPaymentService payments;

    @KafkaListener(topics = "${app.kafka.topics.create-payment}")
    public void onPaymentCreated(ConsumerRecord<String, String> record) {
        try {
            CreatePaymentEvent event = objectMapper.readValue(record.value(), CreatePaymentEvent.class);
            if (event == null || event.orderId() == null || !event.orderId().toString().equals(record.key())) {
                throw new IllegalArgumentException("Invalid CREATE_PAYMENT order key");
            }
            payments.applyResult(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Invalid CREATE_PAYMENT JSON", ex);
        }
    }
}
