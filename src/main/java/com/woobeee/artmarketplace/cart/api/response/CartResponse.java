package com.woobeee.artmarketplace.cart.api.response;

import com.woobeee.artmarketplace.cart.entity.CartStatus;
import java.time.LocalDateTime;
import java.util.List;

public record CartResponse(
        Long cartId,
        Long buyerId,
        String guestToken,
        CartStatus status,
        LocalDateTime expiresAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        List<CartProductResponse> products
) {
}
