package com.woobeee.artmarketplace.order.api.request;

import jakarta.validation.constraints.NotNull;

public record DirectOrderRequest(
        @NotNull(message = "Product ID is required")
        Long productId,

        @NotNull(message = "Address ID is required")
        Long addressId
) {
}
