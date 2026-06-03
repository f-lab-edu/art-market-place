package com.woobeee.artmarketplace.cart.event;

/**
 * BUYER 회원가입/로그인 성공(세션 발급) 직후 auth 도메인이 발행하는 이벤트.
 * cart 도메인의 병합 리스너가 같은 트랜잭션에서 수신해 게스트 장바구니를 회원 장바구니로 병합한다.
 *
 * <p>도메인 경계: 이벤트 타입을 cart 패키지에 두어 auth가 cart의 service/repository/entity를
 * import하지 않고 이 이벤트 타입만 의존하도록 한다(auth → cart 단방향).
 *
 * @param buyerId    인증된 회원(BUYER) 식별자
 * @param guestToken 병합 대상 게스트 토큰(없으면 null/blank — 리스너에서 no-op)
 */
public record MemberAuthenticatedEvent(Long buyerId, String guestToken) {
}
