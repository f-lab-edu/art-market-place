package com.woobeee.artmarketplace.order.exception;

import lombok.Getter;

/**
 * 토스 결제 승인/취소(환불) 실패를 나타내는 order 도메인 예외.
 *
 * <p>토스 응답/SDK 타입이 다른 도메인으로 새지 않도록 order 내부에 둔다.
 * {@code OrderRestControllerAdvice}가 이 예외를 {@code 400}으로 매핑한다.
 */
@Getter
public class TossPaymentException extends RuntimeException {
    /** 토스 에러 코드(예: {@code NOT_FOUND_PAYMENT}, {@code INVALID_REQUEST}). 네트워크 오류면 null일 수 있다. */
    private final String tossCode;

    public TossPaymentException(String tossCode, String message) {
        super(message);
        this.tossCode = tossCode;
    }

    public TossPaymentException(String tossCode, String message, Throwable cause) {
        super(message, cause);
        this.tossCode = tossCode;
    }
}
