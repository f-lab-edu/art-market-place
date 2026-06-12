# 01 — spec-author 구현 계획: 주문 C-2 토스 결제 실연동

- 날짜: 2026-06-12
- 설계: `_workspace/00_design.md` (= `docs/superpowers/specs/2026-06-12-order-c2-toss-design.md`)
- AC 출처: `docs/order/PRD.md` ORDER-AC-25~30 (신규), ORDER-AC-14~16/17 (문구 갱신)
- 범위: C-1의 내부 mock confirm/cancel을 실제 토스 API 호출로 교체. order 도메인 경계 유지.

## 0. 전제 / 확인 사항 (모순 없음)

- **DTO 변경 불필요**: 토스 confirm은 `{paymentKey, orderId, amount}`를 요구한다. 기존 `PaymentConfirmRequest(paymentKey, amount)`는 그대로 두고, 토스 `orderId`는 `OrderService`가 `order.getTossOrderId()`로 주입한다. 토스 `amount`는 검증된 `order.getTotalAmount()`를 보낸다(클라이언트 amount는 사전 일치 검증 용도로만 사용, 토스로는 서버가 신뢰하는 totalAmount를 전송).
- **엔티티/스키마 변경 없음**: `Order`에 `tossOrderId`, `tossPaymentKey`가 이미 존재(C-1). 신규 컬럼 불필요 → `schema-doc-keeper`는 문서(PRD/ARCHITECTURE/ADR)만 동기화, DDL 변경 없음.
- **컨트롤러/엔드포인트 시그니처 변경 없음**: confirm/cancel 경로·body 그대로. 동작(토스 호출 삽입)만 변경.
- 토스 공개 테스트 secret key를 `application.yaml` 기본값으로 둔다(브레인스토밍 결정).

## 1. 토스 API 스펙 (확정)

| 동작 | 메서드·경로 | 요청 body | 인증 |
| --- | --- | --- | --- |
| 결제 승인 | `POST {baseUrl}/v1/payments/confirm` | `{ "paymentKey": ..., "orderId": ..., "amount": ... }` | `Authorization: Basic Base64(secretKey + ":")` |
| 결제 취소(환불) | `POST {baseUrl}/v1/payments/{paymentKey}/cancel` | `{ "cancelReason": ... }` | 동일 |

- `baseUrl` 기본값: `https://api.tosspayments.com`.
- Basic 토큰: `Base64.getEncoder().encodeToString((secretKey + ":").getBytes(UTF_8))` → 헤더 `Authorization: Basic <token>`.
- Content-Type: `application/json`.
- 성공 판정: HTTP 2xx + 응답 JSON `status == "DONE"`(confirm), cancel은 2xx + 취소 반영(`status`가 `CANCELED`/`PARTIAL_CANCELED` 또는 `cancels` 배열 존재) 확인.
- 실패: 4xx/5xx 응답에 `{ "code": ..., "message": ... }` 형태의 토스 에러 본문.

## 2. 신규 파일

### 2.1 `order/config/TossPaymentProperties.java`
- 패턴: `GoogleOauthProperties` 동일(`@ConfigurationProperties` + `@Validated` + `@Component`, lombok `@Getter/@Setter`).
- prefix: `payments.toss`.
- 필드:
  - `@NotBlank String secretKey;`
  - `String baseUrl = "https://api.tosspayments.com";`
  - `long connectTimeoutSeconds = 5;`
  - `long readTimeoutSeconds = 10;`

### 2.2 `order/service/TossPaymentClient.java` (인터페이스) + `TossPaymentRestClient.java` (구현)
- 인터페이스 분리 = `GoogleOauthClient`/`GoogleOauthRestClient` 패턴(테스트에서 모킹 용이).
- 생성자에서 `RestClient.builder().requestFactory(timeouts).baseUrl(properties.getBaseUrl()).build()`.
- 시그니처:
  ```
  TossConfirmResponse confirm(String paymentKey, String orderId, BigDecimal amount);
  TossCancelResponse  cancel(String paymentKey, String cancelReason);
  ```
- confirm 구현:
  - body record `TossConfirmRequest(String paymentKey, String orderId, BigDecimal amount)`.
  - `restClient.post().uri("/v1/payments/confirm").header(AUTHORIZATION, basicAuth()).contentType(APPLICATION_JSON).body(req).retrieve()...`
  - 4xx/5xx → `onStatus`로 토스 에러 본문 파싱 후 `TossPaymentException`(도메인) throw. `RestClientException`도 동일 매핑.
  - 응답 null 또는 `status != DONE` → 예외(승인 미완료).
- cancel 구현: `uri("/v1/payments/{paymentKey}/cancel", paymentKey)`, body `TossCancelRequest(String cancelReason)`. 실패 매핑 동일.
- `basicAuth()`: `"Basic " + Base64.getEncoder().encodeToString((secretKey + ":").getBytes(UTF_8))`.

### 2.3 DTO (`order/service/dto/`)
- `TossConfirmRequest(String paymentKey, String orderId, BigDecimal amount)`
- `TossConfirmResponse(String paymentKey, String orderId, String status, BigDecimal totalAmount)` — `@JsonIgnoreProperties(ignoreUnknown = true)` 또는 record + relaxed binding(토스 응답 필드 다수, 필요 필드만).
- `TossCancelRequest(String cancelReason)`
- `TossCancelResponse(String paymentKey, String status, BigDecimal balanceAmount)` (필요 필드만).
- `TossErrorResponse(String code, String message)` — 에러 본문 파싱용.

### 2.4 `order/exception/TossPaymentException.java`
- `RuntimeException` 서브타입. `code`, `message` 보관.
- `OrderRestControllerAdvice`에 핸들러 추가: `TossPaymentException` → `400`(결제/환불 실패, 토스 사유 메시지 포함). 토스 에러를 그대로 노출하지 않고 도메인 메시지로 감싼다.
  - confirm 실패 → "Payment confirmation failed", cancel 실패 → "Payment cancellation(refund) failed". 토스 code는 로깅/응답 detail에 포함 가능.

## 3. 수정 파일

### 3.1 `order/service/OrderService.java`
- 의존성 추가: `private final TossPaymentClient tossPaymentClient;`

- **`confirmPayment` 수정** — 삽입 위치는 기존 검증 순서를 유지하며 토스 호출만 끼워 넣는다:
  1. `findOwnedOrThrow` → 항목 로드 → `expireIfNeeded` → EXPIRED면 `410`. (변경 없음 — AC-16)
  2. **멱등 가드(토스 호출 전)**: `status == PAID`면 토스 재호출 없이 `toResponse` 반환. (AC-17/AC-30 — 위치가 토스 호출보다 앞이어야 멱등 보장)
  3. `status != PENDING`이면 `409`. (변경 없음)
  4. **요청 amount ↔ totalAmount 사전 검증**: 다르면 토스 호출 전에 `400`. (AC-15 — 토스 미호출)
  5. **토스 confirm 호출**: `TossConfirmResponse resp = tossPaymentClient.confirm(request.paymentKey(), order.getTossOrderId(), order.getTotalAmount());`
     - 클라이언트가 실패 시 `TossPaymentException` throw → advice가 `400`, 주문 PENDING 유지·상품 미전이. (AC-26)
  6. **토스 응답 amount ↔ totalAmount 검증**: `resp.totalAmount().compareTo(order.getTotalAmount()) != 0`이면 `400`(토스 응답 금액 불일치), 전이하지 않음. (AC-27 — 3자 일치 마지막 축)
  7. 모두 통과 → `order.pay(request.paymentKey(), now)` + `items.forEach(sellForOrder)`. (AC-14/AC-25)
     - 비고: `paymentKey`는 `request.paymentKey()`(토스 successUrl이 돌려준 키)를 저장. `resp.paymentKey()`와 일치 검증을 옵션으로 추가 가능(불일치 시 400) — 설계 명시 범위는 아니므로 기본 미포함(YAGNI), 필요 시 구현자 재량 주석.

- **`cancel` 수정** — `PAID` 케이스에만 토스 cancel 삽입:
  - `case PENDING`: 변경 없음(토스 미호출, `cancel()` + `releaseForOrder`). (AC-21)
  - `case PAID`:
    1. **토스 cancel 호출**: `tossPaymentClient.cancel(order.getTossPaymentKey(), "Buyer requested cancellation");`
       - 실패 시 `TossPaymentException` → `400`(환불 실패), 상태/상품 미변경. (AC-29)
    2. 성공 시 `order.refund()` + `items.forEach(restoreSoldForOrder)`. (AC-22/AC-28)
  - `default`(종결 상태): `409`. (변경 없음 — AC-23)
  - 토스 호출이 `order.refund()`(상태 전이)보다 **앞**에 와야 실패 시 트랜잭션 부수효과가 없다. 단, 토스 cancel 성공 후 DB 전이 중 예외가 나면 토스는 이미 취소된 상태로 불일치 가능 — 동기 플로우·테스트키 범위에서는 허용(웹훅/보상 트랜잭션은 범위 외, 설계 §범위 외). 구현 시 주석으로 명시.

### 3.2 `order/exception/OrderRestControllerAdvice.java`
- `@ExceptionHandler(TossPaymentException.class)` 추가 → `400`, `ApiResponse` 패턴 준수. 기존 advice 응답 형식 그대로.

### 3.3 `src/main/resources/application.yaml`
- 신규 키 추가(설정 누락 시 부팅 실패 방지 위해 기본 test secret key 제공):
  ```yaml
  payments:
    toss:
      secret-key: ${TOSS_SECRET_KEY:test_sk_...공개_테스트_시크릿키...}
      base-url: ${TOSS_BASE_URL:https://api.tosspayments.com}
  ```
- `secret-key`는 토스 공개 테스트키 기본값, 운영은 env override.

## 4. 토스 에러 → 도메인 예외 매핑

| 상황 | 토스 응답 | 클라이언트 처리 | advice 결과 |
| --- | --- | --- | --- |
| confirm 4xx (금액 불일치/이미 처리됨/잘못된 키 등) | `{code, message}` | `TossPaymentException(code, message)` | `400` 결제 실패 |
| confirm 2xx지만 `status != DONE` | `status=ABORTED` 등 | `TossPaymentException` | `400` |
| confirm 네트워크/5xx | `RestClientException` | `TossPaymentException`("upstream") | `400` (또는 `502` 검토 — 기본 `400`로 통일, 결제 미완료) |
| cancel 4xx/5xx | 동일 | `TossPaymentException` | `400` 환불 실패 |

- 멱등 충돌(`ALREADY_PROCESSED_PAYMENT`)은 OrderService 멱등 가드(3.1-2)가 토스 호출 자체를 막으므로 정상 흐름에선 도달하지 않는다.

## 5. 프론트엔드 플로우 개요 (참고 — 별도 frontend 작업)

1. `/checkout` "결제하기": 주문 생성(PENDING) → `tossOrderId`/`totalAmount` 확보.
2. 토스 위젯 `requestPayment({ orderId: tossOrderId, orderName, amount: totalAmount, successUrl, failUrl, customerName })`.
3. `successUrl` = `/checkout/success?paymentKey&orderId&amount` → 백엔드 confirm(`POST .../{orderId}/payments/confirm`, body `{paymentKey, amount}`) 호출 → 성공 시 완료.
4. `failUrl` = `/checkout/fail` → 사유 표시.
5. `front/lib/toss.ts`(SDK 로드, `NEXT_PUBLIC_TOSS_CLIENT_KEY`), `@tosspayments/tosspayments-sdk` 의존성 추가.
- 백엔드 confirm은 토스 `orderId`(쿼리)를 받지 않아도 됨 — 서버가 `order.tossOrderId`로 토스 호출. 프론트 쿼리의 `orderId`는 우리 `orderId` 경로변수 매핑에만 사용.

## 6. 스키마 변경 항목

- **없음.** `Order.tossOrderId`/`tossPaymentKey`는 C-1에 존재. `_ddl.sql` 변경 불필요.
- schema-doc-keeper 처리 목록: `docs/order/PRD.md`(본 작업으로 갱신 완료), `docs/order/adr/ADR-004-toss.md`(신규 — 연동 방식·키·멱등·환불·범위외), `docs/ARCHITECTURE.md` order 흐름에 토스 외부호출 1줄 추가, `docs/front/PRD.md` 결제 흐름 갱신.

## 7. 구현 순서 & 완료 판정

| 순서 | 단계 | 산출물 | 커버 AC | 완료 판정 |
| --- | --- | --- | --- | --- |
| 1 | TossPaymentProperties + application.yaml 키 | config + yaml | — | 부팅 시 바인딩, `mvnw test` 컨텍스트 로드 성공 |
| 2 | DTO + TossPaymentException + advice 핸들러 | dto/, exception/ | AC-26/29 매핑 | 컴파일 통과 |
| 3 | TossPaymentClient(인터페이스) + RestClient 구현 | service/ | AC-25/28 | confirm/cancel 시그니처·Basic 인증·에러 매핑 구현, 단위 테스트 모킹 가능 |
| 4 | OrderService.confirmPayment 토스 삽입 | OrderService | AC-14·15·16·17·25·26·27·30 | 멱등 가드가 토스 호출 앞, 3자 검증 모두 존재 |
| 5 | OrderService.cancel(PAID) 토스 삽입 | OrderService | AC-21·22·28·29 | PAID만 cancel 호출, 실패 시 미전이 |
| 6 | 테스트(test-author): TossPaymentClient 모킹으로 AC-25~30 + 14~17/21~22 회귀 | OrderServiceTest | 전체 | `mvnw test ... validate` 통과, 각 AC ID 주석 참조 |
| 7 | 문서(schema-doc-keeper): ADR-004 등 §6 목록 | docs | — | 문서 동기화 |
| 8 | 프론트(frontend) §5 | front/ | — | `tsc` + `npm run build` 통과 |

- 6번에서 `TossPaymentClient`는 모킹: confirm 성공/실패/응답금액불일치, cancel 성공/실패 케이스 스텁으로 AC 검증. 실제 토스 호출은 테스트키 기반 수동 확인(자동 테스트 범위 외).

## 8. 도메인 경계 확인

- 신규 코드는 전부 `com.woobeee.artmarketplace.order` 하위. 외부 PG 호출은 `TossPaymentClient` 단일 진입점.
- 토스 SDK/응답 record는 order 도메인 밖으로 노출되지 않음. 새 도메인 간 의존 없음(product/cart/auth 협력은 C-1 그대로).
