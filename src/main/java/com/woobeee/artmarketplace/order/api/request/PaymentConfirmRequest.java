package com.woobeee.artmarketplace.order.api.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

public record PaymentConfirmRequest(
        @NotNull(message = "Payment key is required")
        String paymentKey,

        @NotNull(message = "Amount is required")
        @Positive(message = "Amount must be positive")
        BigDecimal amount
) {
}
