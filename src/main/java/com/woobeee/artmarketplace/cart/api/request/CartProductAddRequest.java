package com.woobeee.artmarketplace.cart.api.request;

import jakarta.validation.constraints.NotNull;

public record CartProductAddRequest(
        @NotNull(message = "Product ID is required")
        Long productId
) {
}
