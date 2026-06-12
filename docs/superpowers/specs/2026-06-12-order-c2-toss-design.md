# 주문 C-2: 토스 결제 실연동 — 설계

- 날짜: 2026-06-12
- 서브프로젝트: **C. 주문/주문내역 + 토스 결제** 의 **2단계(C-2)**. (C-1 주문 도메인 완료 위에 스택)
- 범위: C-1의 내부 mock confirm/cancel을 **실제 토스 결제 API 연동**으로 교체. 결제위젯(프론트) + 백엔드 confirm/환불.

## 배경 / 확정 결정 (C 브레인스토밍에서 합의)

- 실제 confirm 플로우(공개 테스트키), 결제 후 환불까지.
- C-1에서 `OrderService.confirmPayment`는 내부 전이(`order.pay` + `sellForOrder`), `cancel`은 내부 전이(`restoreSoldForOrder`)만 수행. C-2는 그 사이에 **토스 API 호출**을 삽입.

## 기본값 (이견 없으면 이대로)

- 토스 연동 방식: **결제위젯(Payment Widget) SDK** (`@tosspayments/tosspayments-sdk`의 `widgets`). 결제창 방식 아님.
- 키: 토스 **공개 테스트키**. `TOSS_SECRET_KEY`(백엔드 env, 기본값으로 토스 문서 공개 test secret key), `NEXT_PUBLIC_TOSS_CLIENT_KEY`(프론트, 공개 test client key).
- 웹훅: 미사용(동기 confirm 플로우로 충분, YAGNI).

## 1. 백엔드

- 신규 `order` 도메인 내 `TossPaymentClient`(Spring `RestClient`, `GoogleOauthRestClient` 패턴) + `TossPaymentProperties`(secretKey, baseUrl `https://api.tosspayments.com`).
  - `confirm(paymentKey, orderId, amount)` → `POST /v1/payments/confirm` (Basic 인증: `Base64(secretKey + ":")`). 성공 응답(status=DONE 등) 파싱, 실패 시 토스 에러코드/메시지를 도메인 예외로 매핑.
  - `cancel(paymentKey, cancelReason)` → `POST /v1/payments/{paymentKey}/cancel`. 환불 처리.
- `OrderService.confirmPayment` 수정: 기존 검증(금액 일치·멱등·만료 410) 후, **토스 confirm 호출 성공 시에만** `order.pay()` + `sellForOrder`. 토스 실패면 주문 PENDING 유지(또는 결제 실패 처리)하고 예약은 그대로(만료까지 유효). 멱등: 이미 PAID면 토스 재호출 없이 동일 응답.
  - 토스가 검증하는 `orderId`는 `Order.tossOrderId`, `amount`는 `totalAmount`. 요청 amount ↔ 주문 금액 ↔ 토스 응답 금액 3자 일치 검증.
- `OrderService.cancel` 수정: PAID 주문 취소 시 `tossPaymentKey`로 **토스 cancel 호출 성공 후** `REFUNDED` + `restoreSoldForOrder`. PENDING은 토스 호출 없이 기존대로 CANCELED.
- 신규 엔드포인트: 결제 실패/취소 콜백 기록용은 불필요(프론트 successUrl→기존 confirm 엔드포인트 재사용). failUrl은 프론트 전용.
- AC: `docs/order/PRD.md`에 토스 연동 관련 ORDER-AC 추가(토스 confirm 실패 시 미전이, 금액 3자 불일치 거부, 환불 토스 호출). C-1 AC-14~16의 "내부 전이" 문구를 "토스 confirm 성공 시 전이"로 갱신.

## 2. 프론트엔드

- `/checkout`의 "결제하기"를 **토스 결제위젯 플로우로 교체**:
  1. 주문 생성(PENDING) → `tossOrderId`/`totalAmount` 확보.
  2. 토스 위젯 `requestPayment({ orderId: tossOrderId, orderName, amount, successUrl, failUrl, customerName })`.
  3. 토스 결제 후 `successUrl`(`/checkout/success?paymentKey&orderId&amount`)로 리다이렉트 → 백엔드 confirm 호출(paymentKey, amount) → 성공 시 완료 표시. `failUrl`(`/checkout/fail`)은 사유 표시.
- `front/lib/toss.ts`: 위젯 SDK 로드/초기화 헬퍼(SSR 가드, `NEXT_PUBLIC_TOSS_CLIENT_KEY`).
- `/checkout/success` 페이지를 쿼리 파라미터 기반 confirm 호출로 재작성, `/checkout/fail` 신규.
- 의존성: `@tosspayments/tosspayments-sdk` 추가(`front/package.json`).

## 3. 문서/검증

- `docs/order/PRD.md` AC 갱신 + `docs/order/adr/ADR-004-toss.md`(연동 방식·키·멱등·환불). `docs/front/PRD.md` 결제 흐름 갱신.
- 검증: 백엔드 `mvnw test`(토스 클라이언트는 모킹), 프론트 `tsc`+`build`. 실제 토스 호출은 테스트키 기반 수동 확인(자동 테스트는 RestClient 모킹).

## 범위 외
- 웹훅 수신, 부분 취소, 가상계좌/간편결제별 분기, 정산. (필요 시 후속)
