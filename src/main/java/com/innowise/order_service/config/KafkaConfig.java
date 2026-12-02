package com.innowise.order_service.config;

import com.innowise.order_service.exception.OrderConflictException;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Slf4j
@Configuration(proxyBeanMethods = false)
public class KafkaConfig {

    @Bean
    NewTopic createPaymentTopic(@Value("${app.kafka.topics.create-payment}") String topic) {
        return TopicBuilder.name(topic).partitions(1).replicas(1).build();
    }

    @Bean
    NewTopic createPaymentDeadLetterTopic(@Value("${app.kafka.topics.create-payment}") String topic) {
        return TopicBuilder.name(topic + "-dlt").partitions(1).replicas(1).build();
    }

    @Bean
    DefaultErrorHandler paymentErrorHandler(KafkaTemplate<Object, Object> kafkaTemplate) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate, (record, error) -> {
            log.error("Sending {} partition {} offset {} key {} to DLT",
                    record.topic(), record.partition(), record.offset(), record.key(), error);
            return new TopicPartition(record.topic() + "-dlt", -1);
        });
        recoverer.setFailIfSendResultIsError(true);
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3));
        handler.addNotRetryableExceptions(IllegalArgumentException.class, OrderConflictException.class);
        return handler;
    }
}
