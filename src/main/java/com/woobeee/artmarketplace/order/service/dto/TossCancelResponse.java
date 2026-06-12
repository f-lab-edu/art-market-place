package com.woobeee.artmarketplace.order.service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;

/**
 * 토스 결제 취소(환불) 응답. 필요 필드만 파싱한다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TossCancelResponse(
        String paymentKey,
        String status,
        BigDecimal balanceAmount
) {
}
