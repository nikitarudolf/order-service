package com.innowise.order_service.event;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CreatePaymentEvent(
        @NotNull UUID eventId,
        @NotNull @Pattern(regexp = "CREATE_PAYMENT") String eventType,
        @NotBlank String paymentId,
        @NotNull @Positive Long orderId,
        @NotNull @Positive Long userId,
        @NotNull @Pattern(regexp = "SUCCESS|FAILED") String status,
        @NotNull @Positive BigDecimal paymentAmount,
        @NotNull @PositiveOrZero Long orderRevision,
        @NotNull Instant timestamp,
        @Min(1) @Max(1) int schemaVersion
) {
}
