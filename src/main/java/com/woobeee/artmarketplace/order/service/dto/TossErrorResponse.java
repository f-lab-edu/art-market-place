package com.woobeee.artmarketplace.order.service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 토스 4xx/5xx 에러 본문. {@code {"code": ..., "message": ...}} 형태.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TossErrorResponse(
        String code,
        String message
) {
}
