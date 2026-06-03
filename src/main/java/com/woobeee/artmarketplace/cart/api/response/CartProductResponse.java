package com.woobeee.artmarketplace.cart.api.response;

import java.time.LocalDateTime;

public record CartProductResponse(
        Long cartProductId,
        Long productId,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
