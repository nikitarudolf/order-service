package com.innowise.order_service.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.innowise.order_service.TestcontainersConfiguration;
import com.innowise.order_service.event.CreatePaymentEvent;
import io.jsonwebtoken.Jwts;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;

import javax.crypto.SecretKey;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CreatePaymentIntegrationTest {

    private static final SecretKey KEY = Jwts.SIG.HS256.key().build();
    private static final String TOPIC = "orders-integration-create-payment";
    private static final BigDecimal AMOUNT = new BigDecimal("99.80");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private KafkaTemplate<String, String> kafka;
    @Autowired private KafkaContainer broker;

    private long orderId;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("jwt.secret", () -> Base64.getEncoder().encodeToString(KEY.getEncoded()));
        registry.add("app.kafka.topics.create-payment", () -> TOPIC);
    }

    @BeforeEach
    void createOrder() {
        orderId = insertOrder();
        jdbc.update("""
                INSERT INTO order_items(order_id,item_id,quantity,unit_price,created_at,updated_at)
                SELECT ?,id,2,49.90,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM items WHERE name='Keyboard'
                """, orderId);
    }

    @Test
    void failureLeavesTheOrderNewAndDuplicatesCannotUndoAcceptedPayment() throws Exception {
        CreatePaymentEvent failure = event(orderId, "FAILED");
        send(failure);
        awaitProcessed();
        assertThat(orderStatus(orderId)).isEqualTo("NEW");

        CreatePaymentEvent success = event(orderId, "SUCCESS");
        send(success);
        send(success);
        send(failure);
        awaitProcessed();

        assertThat(orderStatus(orderId)).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT accepted_payment_id FROM orders WHERE id=?", String.class, orderId))
                .isEqualTo(success.paymentId());
        try (var consumer = consumerAtStartOfDlt()) {
            assertThat(consumer.poll(Duration.ofSeconds(1)).records(new TopicPartition(TOPIC + "-dlt", 0)))
                    .noneMatch(record -> record.key().equals(Long.toString(orderId)));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sendsConflictToDltWhenOrderWasCancelledOrEditedAtSamePrice(boolean cancel) throws Exception {
        CreatePaymentEvent success = event(orderId, "SUCCESS");
        long itemId = jdbc.queryForObject("SELECT item_id FROM order_items WHERE order_id=?", Long.class, orderId);
        String update = cancel ? "{\"status\":\"CANCELLED\"}"
                : "{\"items\":[{\"itemId\":" + itemId + ",\"quantity\":2}]}";
        mvc.perform(patch("/api/v1/orders/{id}", orderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isOk());

        try (var consumer = consumerAtStartOfDlt()) {
            send(success);
            var deadLetter = await().atMost(Duration.ofSeconds(20)).until(() ->
                    consumer.poll(Duration.ofMillis(200)).records(new TopicPartition(TOPIC + "-dlt", 0))
                            .stream().filter(record -> record.key().equals(Long.toString(orderId)))
                            .findFirst().orElse(null), java.util.Objects::nonNull);
            assertThat(mapper.readValue(deadLetter.value(), CreatePaymentEvent.class)).isEqualTo(success);
            assertThat(deadLetter.headers().lastHeader(KafkaHeaders.DLT_EXCEPTION_MESSAGE)).isNotNull();
        }
        assertThat(orderStatus(orderId)).isEqualTo(cancel ? "CANCELLED" : "NEW");
        assertThat(jdbc.queryForObject("SELECT total_price FROM orders WHERE id=?", BigDecimal.class, orderId))
                .isEqualByComparingTo(AMOUNT);
        assertThat(jdbc.queryForObject("SELECT accepted_payment_id FROM orders WHERE id=?", String.class, orderId))
                .isNull();
    }

    private long insertOrder() {
        return jdbc.queryForObject("""
                INSERT INTO orders(user_id,status,total_price,created_at,updated_at)
                VALUES(7,'NEW',99.80,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) RETURNING id
                """, Long.class);
    }

    private void awaitProcessed() throws Exception {
        long nextOrder = insertOrder();
        send(event(nextOrder, "SUCCESS"));
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(orderStatus(nextOrder)).isEqualTo("PAID"));
    }

    private String orderStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String.class, id);
    }

    private KafkaConsumer<String, String> consumerAtStartOfDlt() {
        var consumer = new KafkaConsumer<String, String>(
                Map.of("bootstrap.servers", broker.getBootstrapServers(), "enable.auto.commit", false),
                new StringDeserializer(), new StringDeserializer());
        var partitions = List.of(new TopicPartition(TOPIC + "-dlt", 0));
        consumer.assign(partitions);
        consumer.seekToBeginning(partitions);
        return consumer;
    }

    private void send(CreatePaymentEvent event) throws Exception {
        kafka.send(TOPIC, event.orderId().toString(), mapper.writeValueAsString(event)).get(10, TimeUnit.SECONDS);
    }

    private CreatePaymentEvent event(long id, String status) {
        return new CreatePaymentEvent(UUID.randomUUID(), "CREATE_PAYMENT", UUID.randomUUID().toString(), id,
                7L, status, AMOUNT, 0L, Instant.now(), 1);
    }

    private String bearer() {
        return "Bearer " + Jwts.builder().subject("7").claim("role", "USER").claim("type", "access")
                .expiration(Date.from(Instant.now().plusSeconds(120))).signWith(KEY).compact();
    }
}
