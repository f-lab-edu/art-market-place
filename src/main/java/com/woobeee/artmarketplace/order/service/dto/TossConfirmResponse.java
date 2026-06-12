package com.woobeee.artmarketplace.order.service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;

/**
 * 토스 결제 승인 응답. 토스는 다수의 필드를 반환하지만 order 도메인이 신뢰·검증에 사용하는
 * 필드만 파싱한다(알 수 없는 필드는 무시).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TossConfirmResponse(
        String paymentKey,
        String orderId,
        String status,
        BigDecimal totalAmount
) {
    public boolean isDone() {
        return "DONE".equals(status);
    }
}
