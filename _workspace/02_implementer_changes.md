# 02 — backend-implementer 변경 기록: 주문 C-2 토스 결제 실연동

- 날짜: 2026-06-12
- 계획: `_workspace/01_spec-author_plan.md` / 설계: `_workspace/00_design.md`
- 범위: C-1 내부 mock confirm/cancel → 실제 토스 API 호출. order 도메인 경계 유지, DTO/엔티티/스키마 변경 없음.
- 빌드: 프로젝트 타깃은 Java 25이나 로컬에 JDK21만 존재 → `-Dmaven.compiler.release=21` best-effort 컴파일 통과(메인 소스). 프로젝트 설정(pom release 25)은 변경하지 않음.

## 추가 파일

| 파일 | 역할 |
| --- | --- |
| `order/config/TossPaymentProperties.java` | `@ConfigurationProperties("payments.toss")` — `secretKey`(@NotBlank), `baseUrl`(기본 `https://api.tosspayments.com`), `connectTimeoutSeconds=5`, `readTimeoutSeconds=10`. `GoogleOauthProperties` 스타일(@Getter/@Setter/@Validated/@Component). |
| `order/service/TossPaymentClient.java` | 인터페이스(모킹용). `confirm`/`cancel` 시그니처. |
| `order/service/TossPaymentRestClient.java` | 구현. Spring `RestClient`, Basic 인증, 토스 에러→도메인 예외 매핑. `GoogleOauthRestClient` 패턴. |
| `order/service/dto/TossConfirmRequest.java` | `{paymentKey, orderId, amount}` 요청 body. |
| `order/service/dto/TossConfirmResponse.java` | `{paymentKey, orderId, status, totalAmount}` (필요 필드만, `@JsonIgnoreProperties(ignoreUnknown=true)`, `isDone()` 헬퍼). |
| `order/service/dto/TossCancelRequest.java` | `{cancelReason}`. |
| `order/service/dto/TossCancelResponse.java` | `{paymentKey, status, balanceAmount}`. |
| `order/service/dto/TossErrorResponse.java` | `{code, message}` 에러 본문. |
| `order/exception/TossPaymentException.java` | `RuntimeException`. `tossCode`(nullable) + message. |

## 수정 파일

| 파일 | 변경점 |
| --- | --- |
| `order/service/OrderService.java` | `TossPaymentClient` 주입. `confirmPayment`/`cancel`에 토스 호출 삽입(아래). |
| `order/exception/OrderRestControllerAdvice.java` | `@ExceptionHandler(TossPaymentException.class)` → `400` + `ApiResponse.fail` (메시지 노출, tossCode는 로깅). |
| `src/main/resources/application.yaml` | `payments.toss.*` 블록 추가. |

## TossPaymentClient 시그니처

```java
TossConfirmResponse confirm(String paymentKey, String orderId, BigDecimal amount);
TossCancelResponse  cancel(String paymentKey, String cancelReason);
```

- 인증: `Authorization: Basic Base64(secretKey + ":")`, `Content-Type: application/json`.
- `confirm`: `POST /v1/payments/confirm`, body `{paymentKey, orderId, amount}`.
  - 2xx + `status == "DONE"` → `TossConfirmResponse` 반환(응답 `totalAmount` 포함).
  - 4xx/5xx(`onStatus`로 토스 `{code,message}` 파싱) → `TossPaymentException`.
  - 2xx지만 `status != DONE` 또는 null → `TossPaymentException`(미완료).
  - `RestClientException`(네트워크/5xx) → `TossPaymentException`("upstream error").
- `cancel`: `POST /v1/payments/{paymentKey}/cancel`, body `{cancelReason}`. 실패/네트워크 → `TossPaymentException`.
- 토스 응답/에러 타입은 모두 order 도메인 내부에만 존재(경계 유지).

## OrderService.confirmPayment 수정점 (검증 순서)

1. `findOwnedOrThrow` → 항목 로드 → `expireIfNeeded` → EXPIRED면 `410`. (기존, ORDER-AC-16)
2. **멱등 가드(토스 호출 전)**: `status == PAID`면 `toResponse` 반환, 토스 미호출. (ORDER-AC-17/30)
3. `status != PENDING`이면 `409`. (기존)
4. **사전 금액 검증**: 요청 `amount != totalAmount`면 토스 호출 전 `400`, 미전이. (ORDER-AC-15)
5. **토스 confirm 호출**: `tossPaymentClient.confirm(request.paymentKey(), order.getTossOrderId(), order.getTotalAmount())`. 실패 → `TossPaymentException`(400), PENDING 유지·상품 미전이. (ORDER-AC-26)
6. **응답 금액 검증**: `confirmResponse.totalAmount() != totalAmount`(또는 null)면 `400`, 미전이. (ORDER-AC-27 — 3자 일치 마지막 축)
7. 통과 시 `order.pay(request.paymentKey(), now)` + `items.forEach(sellForOrder)`. (ORDER-AC-14/25)
   - paymentKey는 요청 키 저장(설계 §3.1, 응답 키 일치 검증은 YAGNI로 미포함).

## OrderService.cancel 수정점

- `case PENDING`: 변경 없음 — `order.cancel()` + `releaseForOrder` (토스 미호출). (ORDER-AC-21)
- `case PAID`: **토스 cancel 먼저 호출** `tossPaymentClient.cancel(order.getTossPaymentKey(), "Buyer requested cancellation")` → 성공 시에만 `order.refund()` + `restoreSoldForOrder`. 실패 시 `TossPaymentException`(400), 상태/상품 미변경. (ORDER-AC-28/29)
  - 토스 호출이 상태 전이보다 앞 → 실패 시 트랜잭션 부수효과 없음. (취소 성공 후 DB 전이 예외 시 불일치 가능 — 동기/테스트키 범위 허용, 웹훅/보상은 범위 외)
- `default`(종결 상태): `409`. (기존, ORDER-AC-23)

## ORDER-AC 매핑

| AC | 커버 위치 |
| --- | --- |
| ORDER-AC-14 | confirmPayment 7 (pay + sellForOrder) |
| ORDER-AC-15 | confirmPayment 4 (사전 금액검증, 토스 미호출 400) |
| ORDER-AC-16 | confirmPayment 1 (EXPIRED 410, 토스 호출 전) |
| ORDER-AC-17/30 | confirmPayment 2 (PAID 멱등, 토스 미호출) |
| ORDER-AC-25 | confirmPayment 5+7 (DONE 성공 시에만 전이) |
| ORDER-AC-26 | confirmPayment 5 (토스 실패 → 400, 미전이) |
| ORDER-AC-27 | confirmPayment 6 (응답 amount 불일치 400) |
| ORDER-AC-21 | cancel PENDING |
| ORDER-AC-22 | cancel PAID (refund + restoreSoldForOrder) |
| ORDER-AC-28 | cancel PAID (토스 cancel 성공 후 전이) |
| ORDER-AC-29 | cancel PAID (토스 cancel 실패 → 400, 미전이) |

## application.yaml 키

```yaml
payments:
  toss:
    secret-key: ${TOSS_SECRET_KEY:test_sk_zXLkKEypNArWmo50nX3lmeaxYG5R}  # 토스 공개 테스트 secret key
    base-url: ${TOSS_BASE_URL:https://api.tosspayments.com}
    connect-timeout-seconds: 5
    read-timeout-seconds: 10
```

## 도메인 경계 / 이벤트

- 신규 코드 전부 `com.woobeee.artmarketplace.order` 하위. 새 교차 도메인 의존/이벤트 없음(product/cart/auth 협력은 C-1 그대로 `ProductService` 호출).
- 외부 PG 호출은 `TossPaymentClient` 단일 진입점.

## 테스트/문서 후속(다른 에이전트)

- test-author: `TossPaymentClient` 모킹으로 ORDER-AC-25~30 + 14~17/21~22 회귀. confirm 성공/실패/응답금액불일치, cancel 성공/실패 스텁.
- schema-doc-keeper: 스키마 변경 없음. `docs/order/adr/ADR-004-toss.md`(신규), `docs/ARCHITECTURE.md` order 흐름 1줄, `docs/front/PRD.md` 결제 흐름. (DDL 변경 불필요)
