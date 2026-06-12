package com.woobeee.artmarketplace.order.api.request;

import jakarta.validation.constraints.NotNull;

public record CreateOrderRequest(
        @NotNull(message = "Address ID is required")
        Long addressId
) {
}
