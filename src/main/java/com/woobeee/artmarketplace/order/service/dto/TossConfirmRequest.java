package com.woobeee.artmarketplace.order.service.dto;

import java.math.BigDecimal;

/**
 * 토스 결제 승인 요청 body. {@code POST /v1/payments/confirm}.
 */
public record TossConfirmRequest(
        String paymentKey,
        String orderId,
        BigDecimal amount
) {
}
