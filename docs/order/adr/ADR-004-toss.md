# ADR-004. 토스페이먼츠 실연동: 결제위젯 + 서버 동기 confirm/cancel

- 상태: 적용
- 범위: order (C-2 결제 승인·환불의 외부 PG 연동). front 결제 흐름 포함.

## 맥락

C-1에서 결제 승인(`POST .../orders/{orderId}/payments/confirm`)과 취소는 외부 PG 없이 내부 상태 전이(`PENDING→PAID`, `PAID→REFUNDED`)까지만 수행했다(mock). C-2는 실제 토스페이먼츠로 결제를 승인·환불해야 한다. ADR-003은 향후 과제로 "외부 호출이 끼는 결제 트랜잭션 경계 재검토(외부 호출 후 상태 전이 분리, 멱등 키)"를 남겼다. 외부 호출을 끼우면서 도메인 경계(타 도메인으로 토스 타입 유출 금지), 금액 신뢰(클라이언트 값 불신), 멱등성, 부분 상태 방지를 어떻게 지킬지 결정해야 한다.

## 결정

### 연동 방식 — 결제위젯 + 서버 confirm (웹훅 미사용)

프론트는 토스 결제위젯(`@tosspayments/tosspayments-sdk` v2)으로 결제 수단을 띄우고 `requestPayment`를 호출한다. 결제 인증이 끝나면 토스가 `successUrl`로 `paymentKey`/`orderId`/`amount`를 돌려주고, 프론트가 이를 백엔드 결제 승인 API로 전달한다. 백엔드는 토스 `POST /v1/payments/confirm`을 **서버에서 동기 호출**해 결제를 최종 승인한다. **승인이 성공(status `DONE`)한 경우에만** `PENDING→PAID` 전이가 일어난다. 결제 결과는 동기 confirm으로 확정하며 **웹훅은 사용하지 않는다**(테스트키·동기 confirm 범위).

### 인증 / 엔드포인트

- 인증: `Authorization: Basic Base64(secretKey + ":")` — 시크릿 키 뒤에 콜론을 붙여 Base64 인코딩(비밀번호 공란), `Content-Type: application/json`.
- 승인: `POST /v1/payments/confirm`, body `{ paymentKey, orderId, amount }`(`orderId`는 주문의 `tossOrderId`, `amount`는 서버가 신뢰하는 `totalAmount`).
- 취소(환불): `POST /v1/payments/{paymentKey}/cancel`, body `{ cancelReason }`.
- 베이스 URL `https://api.tosspayments.com`(설정 가능). connect 5s / read 10s 타임아웃.

### 단일 진입점 / 도메인 경계

토스 호출은 order 도메인 내부의 `TossPaymentClient`(인터페이스) 단일 진입점으로만 한다. 구현은 Spring `RestClient` 기반 `TossPaymentRestClient`(`GoogleOauthRestClient` 패턴). 토스 요청/응답/에러 DTO(`TossConfirmRequest/Response`, `TossCancelRequest/Response`, `TossErrorResponse`)는 모두 order 내부에만 존재한다. 토스 4xx/5xx 응답·네트워크 오류는 클라이언트에서 모두 `TossPaymentException`(order 도메인 예외)으로 매핑해, 토스 SDK/응답 타입이 다른 도메인으로 새지 않게 한다(ADR-003의 단방향 경계 연장). 테스트는 `TossPaymentClient` 인터페이스를 모킹한다.

### 검증·전이 규칙

`OrderService.confirmPayment`는 토스 호출 전후로 다음을 순서대로 강제한다.

1. **만료 우선**: lazy 만료로 `EXPIRED` 전이되면 토스 호출 전에 `410 Gone`(만료 주문 결제 불가).
2. **멱등 가드(토스 호출 전)**: 이미 `PAID`면 토스를 **재호출하지 않고** 동일 응답을 반환한다(중복 전이/부수효과 없음).
3. `PENDING`이 아닌 비종결 상태는 `409`.
4. **사전 금액 검증**: 요청 `amount != totalAmount`면 토스 호출 전에 `400`, 미전이.
5. **토스 confirm 호출**: 성공(`DONE`)한 경우에만 다음 단계로. 실패(에러 응답/4xx/5xx/네트워크) → `TossPaymentException` → `400`, `PENDING` 유지·상품 미전이(예약은 만료까지 유효).
6. **응답 금액 검증**: 토스 응답 `totalAmount != 주문 totalAmount`(또는 null)면 `400`, 미전이.
7. 통과 시에만 `order.pay(paymentKey, now)` + 상품 `RESERVED→SOLD_OUT`.

= **금액 3자 일치 검증**: 요청 `amount` ↔ 주문 `totalAmount` ↔ 토스 응답 `amount`가 모두 일치해야 전이한다.

취소(`OrderService.cancel`):

- `PENDING`: 토스 호출 없이 `CANCELED` + 상품 예약 해제(미결제이므로 환불 대상 아님).
- `PAID`: `tossPaymentKey`로 토스 cancel을 **먼저** 호출해 성공한 경우에만 `REFUNDED` + 상품 `SOLD_OUT→ACTIVE` 복구. 실패 시 `TossPaymentException` → `400`, 상태·상품 미변경.
- 종결 상태(`CANCELED`/`REFUNDED`/`EXPIRED`): `409`.

### 실패 미전이 / 부수효과 차단

토스 호출을 상태 전이보다 **앞**에 두어, 토스 실패 시 트랜잭션 부수효과(DB 전이·상품 전이)가 남지 않게 한다. 결제 키는 요청 키를 저장한다(응답 키 일치 검증은 YAGNI로 미포함).

### 설정 / 키

- 시크릿 키는 `payments.toss.secret-key`(`@ConfigurationProperties` + `@Validated @NotBlank`), 환경변수 `TOSS_SECRET_KEY`로 주입. 기본값은 토스 **공개 테스트 시크릿 키**(`test_sk_...`)로, 미설정 환경에서도 동작한다.
- 프론트 클라이언트 키는 `NEXT_PUBLIC_TOSS_CLIENT_KEY`(공개 테스트 클라이언트 키).

## 근거

- 결제위젯 + 서버 confirm은 토스 표준 인티그레이션이며, 금액 최종 확정을 서버가 통제(클라이언트 `amount` 불신, 3자 검증)할 수 있다.
- 단일 진입점·예외 매핑으로 토스 타입을 order 안에 가둬 ADR-003의 단방향 도메인 경계를 외부 PG에도 확장한다.
- 토스 호출을 상태 전이 앞에 두는 동기 흐름은 테스트키·소규모 트래픽에서 부분 상태를 만들지 않고 단순하다.
- 멱등 가드(이미 `PAID`면 토스 무호출)로 successUrl 재요청·중복 제출에도 중복 승인/전이를 막는다.

## 트레이드오프 / 한계

- 동기 confirm은 토스 응답 시간만큼 결제 트랜잭션을 점유한다(타임아웃으로 상한).
- `PAID` 취소에서 토스 cancel은 성공했는데 직후 DB 전이가 예외로 실패하면 토스↔DB 불일치가 가능하다(동기·테스트키 범위 허용). 웹훅/보상 트랜잭션은 범위 외.
- 응답 `paymentKey`와 요청 `paymentKey` 일치 검증은 하지 않는다(YAGNI).
- 공개 테스트 시크릿 키를 기본값으로 두므로, 운영 전환 시 반드시 실제 키를 `TOSS_SECRET_KEY`로 주입해야 한다.

## 향후 과제

- 운영 키 분리·시크릿 관리(환경변수 → 시크릿 매니저).
- 웹훅 수신으로 비동기 결제수단(가상계좌 등)·승인 누락 복구 지원, 토스 cancel 후 DB 전이 실패에 대한 보상 트랜잭션.
- 다건/부분 취소, 멱등 키(`Idempotency-Key`) 헤더 활용.
