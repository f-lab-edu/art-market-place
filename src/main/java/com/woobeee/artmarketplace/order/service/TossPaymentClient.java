package com.woobeee.artmarketplace.order.service;

import com.woobeee.artmarketplace.order.service.dto.TossCancelResponse;
import com.woobeee.artmarketplace.order.service.dto.TossConfirmResponse;
import java.math.BigDecimal;

/**
 * 토스페이먼츠 결제 API 호출 경계. order 도메인의 외부 PG 단일 진입점이다.
 *
 * <p>구현은 {@link TossPaymentRestClient}이며, 테스트에서는 이 인터페이스를 모킹한다.
 */
public interface TossPaymentClient {
    /**
     * 결제 승인. {@code POST /v1/payments/confirm}.
     *
     * @param paymentKey 토스 successUrl이 돌려준 결제 키
     * @param orderId    토스 주문 식별자({@code Order.tossOrderId})
     * @param amount     서버가 신뢰하는 결제 금액({@code Order.totalAmount})
     * @return 승인 응답(status {@code DONE})
     * @throws com.woobeee.artmarketplace.order.exception.TossPaymentException 승인 실패/미완료/네트워크 오류 시
     */
    TossConfirmResponse confirm(String paymentKey, String orderId, BigDecimal amount);

    /**
     * 결제 취소(환불). {@code POST /v1/payments/{paymentKey}/cancel}.
     *
     * @param paymentKey   취소 대상 결제 키({@code Order.tossPaymentKey})
     * @param cancelReason 취소 사유
     * @return 취소 응답
     * @throws com.woobeee.artmarketplace.order.exception.TossPaymentException 취소 실패/네트워크 오류 시
     */
    TossCancelResponse cancel(String paymentKey, String cancelReason);
}
