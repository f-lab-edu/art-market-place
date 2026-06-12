# 05 — qa-verifier 검증 리포트: 주문 C-2 토스 결제 실연동

- 날짜: 2026-06-12
- 대상: TossPaymentClient/RestClient/Properties, OrderService confirm/cancel, application.yaml `payments.toss`, OrderServiceTest 토스 모킹, 프론트(`@tosspayments/tosspayments-sdk`, lib/toss.ts, /checkout, /checkout/success, /checkout/fail), 문서(ADR-004/ARCHITECTURE/front PRD/CLAUDE.md)
- 입력: `_workspace/02~04`, `docs/order/PRD.md`(AC-14~17,21~23,25~30), `docs/order/adr/ADR-004-toss.md`
- 환경 제약: 로컬 JDK 25 없음(17·21). 모든 백엔드 명령 `JAVA_HOME=$(/usr/libexec/java_home -v 21) ./mvnw -o -Dmaven.compiler.release=21 -Dmaven.compiler.source=21 -Dmaven.compiler.target=21 …` best-effort. C-2는 스키마 무변경.

## 최종 판정: PASS (게이트 통과, 환경 SKIP 1건 + 문서 nit 1건)

| 단계 | 명령/대상 | 결과 |
| --- | --- | --- |
| 1. 프론트 타입체크 | `npx tsc --noEmit` | **PASS** (출력 없음, exit 0) |
| 1. 프론트 빌드 | `npm run build` | **PASS** (exit 0, 21/21 페이지, /checkout/fail·/checkout/success 라우트 포함) |
| 2a. 백엔드 test-compile | best-effort JDK21 | **PASS** (exit 0) |
| 2b. OrderServiceTest | best-effort JDK21 (Mockito, DB/네트워크 불필요) | **PASS** (27 tests, 0 fail/error/skip) |
| 2c. 회귀(전 단위테스트, DB의존 2건 제외) | best-effort JDK21 | **PASS** (90 tests, 0 fail/error/skip) |
| 2d. SchemaValidationTest | DB 자격증명 불일치 | **SKIP(환경)** — 아래 사유 |
| 3. 교차검증(API↔문서↔프론트) | 수동 대조 | **PASS** (nit 1건) |

## 단계 1 — 프론트 (PASS)

- `npx tsc --noEmit`: 출력 없음, exit 0. 신규 lib/toss.ts·success·fail 포함 타입 오류 0.
- `npm run build`: exit 0. 빌드 로그 발췌:
  ```
  ✓ Generating static pages (21/21)
  ├ ○ /checkout                            5.01 kB         118 kB
  ├ ○ /checkout/fail                       1.9 kB          107 kB
  ├ ○ /checkout/success                    1.85 kB         115 kB
  ```
  신규 `/checkout/fail`·`/checkout/success` 라우트가 정상 빌드됨(Suspense로 useSearchParams 감싸 prerender 오류 없음).

## 단계 2 — 백엔드 best-effort (PASS / SchemaValidation은 환경 SKIP)

- `OrderServiceTest`: `Tests run: 27, Failures: 0, Errors: 0, Skipped: 0`.
  - 토스 시나리오 stub/verify 확인(코드 인용):
    - 성공+금액일치: `verify(tossPaymentClient).confirm("pay-key-1", order.getTossOrderId(), new BigDecimal("350.00"))`, `verify(productService).sellForOrder(101L)`.
    - 사전 금액불일치(AC-15): `verify(tossPaymentClient, never()).confirm(...)` + sell never.
    - 만료(AC-16): release + `verify(tossPaymentClient, never()).confirm(...)`.
    - 멱등 PAID(AC-17/30): `verify(tossPaymentClient, never()).confirm(...)` + sell never.
    - confirm 실패(AC-26): `thenThrow(new TossPaymentException(...))` → `isInstanceOf(TossPaymentException.class)`, sell/release never(상품 RESERVED 유지).
    - 토스 응답 금액불일치(AC-27): `thenReturn`(amount≠total) → sell never.
    - cancel PENDING(AC-21): `verify(tossPaymentClient, never()).cancel(...)`.
    - cancel PAID(AC-22/28): `verify(tossPaymentClient).cancel(eq("pay-key-1"), anyString())` 후 restoreSoldForOrder.
    - cancel 실패(AC-29): cancel `thenThrow` → 예외 전파, restore/release never.
- 회귀: auth/product/cart/order 전 단위테스트 `Tests run: 90, Failures: 0, Errors: 0, Skipped: 0`, BUILD SUCCESS. C-1 회귀(주문 생성/조회/만료/취소 등) 그린.
- **SchemaValidationTest SKIP 사유(환경, 코드 결함 아님):**
  - DB(PG 9432, `management-postgres` 컨테이너)는 떠 있으나 `application.yaml` 자격증명과 불일치 → 컨텍스트 초기화 단계에서 `FATAL: password authentication failed for user "root"`로 실패. JDBC 연결 단계에서 끊겨 **스키마/매핑 검증 로직은 실행조차 안 됨**.
  - **C-2는 엔티티/DTO/스키마 변경이 0건**(04_schema-doc 문서, OrderResponse·PaymentConfirmRequest 무변경 코드로 확인). SchemaValidationTest는 C-1에서 PASS했고 C-2 델타가 없으므로 환경 SKIP이 정합성에 영향 없음. 실패 원인은 순수 환경(DB 계정), C-2 변경과 무관.

## 단계 3 — 교차검증 (PASS, nit 1)

### 토스 confirm/cancel 경로·인증·검증 규칙: 코드 ↔ ADR-004 ↔ PRD 일치
| 항목 | 코드 | 문서 |
| --- | --- | --- |
| confirm 엔드포인트 | `POST /v1/payments/confirm` (TossPaymentRestClient) | ADR-004 L19, PRD AC-25 |
| cancel 엔드포인트 | `POST /v1/payments/{paymentKey}/cancel` | ADR-004 L20, PRD AC-28 |
| 인증 | `Basic Base64(secretKey + ":")` — `basicAuth()`가 `(secretKey + ":")` UTF-8 Base64 | ADR-004 L18 일치 |
| status DONE | `TossConfirmResponse.isDone()` = `"DONE".equals(status)`, 미완료 시 예외 | ADR-004 L14/35 |
| 검증 순서 | OrderService: 410(만료)→PAID 멱등(토스 무호출)→409→사전 amount(400)→토스 confirm→응답 amount(400) | ADR-004 L31~36, PRD AC-14~17/25~27 일치 |
| 금액 3자 | 요청 amount==total(사전) ∧ 응답 totalAmount==total | ADR-004 L39, PRD AC-27 |
| 멱등(PAID면 never) | `if status==PAID return toResponse` (토스 호출 전) | ADR-004 L32/61, PRD AC-30 |
| cancel PAID 순서 | 토스 cancel 먼저 → 성공 시에만 refund+restore | ADR-004 L44, PRD AC-28/29 |
| 예외 매핑 | `TossPaymentException` → advice `@ResponseStatus(BAD_REQUEST)` + `ApiResponse.fail` (tossCode 로깅) | ADR-004 L35/44(400) |

### 프론트 ↔ 백엔드 경계
- `OrderResponse`(백엔드) ↔ `Order`(front lib/types.ts): `tossOrderId:String/string`, `tossPaymentKey:String/string|null`, `totalAmount` 등 필드·옵셔널 일치.
- `PaymentConfirmRequest`: 백엔드 `{paymentKey, amount}` ↔ front `{paymentKey, amount}` 일치. confirm 경로 `POST /api/buyers/{buyerId}/orders/{orderId}/payments/confirm` (front orderAPI) — 백엔드 매핑과 일치.
- tossOrderId→PK 매핑: checkout `rememberOrderMapping(order.tossOrderId, order.id)` → success `recallOrderId(tossOrderId)` + 폴백 `orders.find(o => o.tossOrderId === tossOrderId)`. successUrl이 tossOrderId만 돌려주는 제약을 정확히 보상. confirm은 우리 PK를 path로 호출.
- requestPayment: `orderId: order.tossOrderId`, `successUrl=/checkout/success`, `failUrl=/checkout/fail`. 토스 successUrl 쿼리(paymentKey/orderId/amount)를 success 페이지가 그대로 파싱. StrictMode 중복 confirm은 `confirmedRef`로 가드.

### 설정 키 일치
- `application.yaml` `payments.toss.{secret-key,base-url,connect-timeout-seconds,read-timeout-seconds}` ↔ `TossPaymentProperties.{secretKey,baseUrl,connectTimeoutSeconds,readTimeoutSeconds}`(@ConfigurationProperties("payments.toss"), relaxed binding) 일치.
- `secret-key` 기본값 = 토스 공개 테스트 키, `${TOSS_SECRET_KEY}`·`${TOSS_BASE_URL}` 오버라이드 ↔ CLAUDE.md L115 일치. 프론트 `NEXT_PUBLIC_TOSS_CLIENT_KEY` ↔ CLAUDE.md L116, lib/toss.ts 폴백 일치.

## 발견 항목

- **[nit, 문서] ADR-004 L14**: SDK 패키지명을 `@tosspayments/payment-widget-sdk`로 기재. 실제 설치/사용 패키지는 `@tosspayments/tosspayments-sdk`(v2, front/package.json `^2.7.1`, lib/toss.ts import). 설계 spec(`docs/superpowers/specs/2026-06-12-order-c2-toss-design.md`)은 올바른 이름 사용. 코드/빌드/동작에는 영향 없는 문서 오기 → schema-doc-keeper 1줄 수정 권장(비차단).

## 회귀 비교 (이전 리포트 대비)

- C-1 대비 백엔드 단위테스트 회귀 없음(OrderServiceTest 토스 stub 추가로 27건, auth/product/cart 무변경 그린). 프론트 빌드 회귀 없음(기존 라우트 정상 + 신규 2건).

## 미해결 / 범위 밖

- SchemaValidationTest·ArtMarketPlaceApplicationTests: DB 자격증명 정합 환경(또는 JDK25)에서 1회 재실행 권장(현 환경 SKIP). C-2 델타 없음으로 정합성 게이트엔 영향 없음.
- `TossPaymentRestClient`(실제 RestClient 토스 에러→예외 매핑)·advice 400 매핑의 통합/컨트롤러 테스트는 본 검증 범위 밖(test-author 기록상 백로그). 동기 confirm·테스트키 범위에서 웹훅/보상 트랜잭션은 설계상 범위 외.
