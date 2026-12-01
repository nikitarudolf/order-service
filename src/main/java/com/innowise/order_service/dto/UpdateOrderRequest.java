package com.innowise.order_service.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import com.innowise.order_service.entity.OrderStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Builder;

import java.util.List;

@Builder(builderClassName = "JsonBuilder", builderMethodName = "")
@JsonDeserialize(builder = UpdateOrderRequest.JsonBuilder.class)
public record UpdateOrderRequest(
        @JsonSetter(nulls = Nulls.FAIL) OrderStatus status,
        @JsonSetter(nulls = Nulls.FAIL) @Size(min = 1, max = 100) List<@NotNull @Valid OrderItemRequest> items
) {
    @JsonPOJOBuilder(withPrefix = "")
    static class JsonBuilder {
    }
}
