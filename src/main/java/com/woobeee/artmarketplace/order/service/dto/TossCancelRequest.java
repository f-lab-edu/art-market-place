package com.woobeee.artmarketplace.order.service.dto;

/**
 * 토스 결제 취소(환불) 요청 body. {@code POST /v1/payments/{paymentKey}/cancel}.
 */
public record TossCancelRequest(
        String cancelReason
) {
}
