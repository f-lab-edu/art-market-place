# 03 — test-author 커버리지: 주문 C-2 토스 연동

- 날짜: 2026-06-12
- 대상: `src/test/java/com/woobeee/artmarketplace/order/service/OrderServiceTest.java`
- 입력: PRD AC (ORDER-AC-14~17 갱신, 25~30 신규), `_workspace/02_implementer_changes.md` (TossPaymentClient 시그니처, confirmPayment/cancel 검증 순서)
- 방식: `TossPaymentClient`를 `@Mock`으로 주입(Mockito 단위테스트, DB/네트워크 불필요). 기존 OrderServiceTest 스타일·픽스처 재사용.
- 컴파일: `./mvnw test-compile -Dmaven.compiler.release=21` 통과(로컬 JDK21). 전체 실행은 qa-verifier.

## 공통 변경

- `@Mock TossPaymentClient tossPaymentClient` 추가 → `@InjectMocks OrderService`에 주입.
- 픽스처 추가: `tossConfirmDone(paymentKey, tossOrderId, totalAmount)`(status `DONE`), `tossCancelResponse(paymentKey, balanceAmount)`(status `CANCELED`).
- 클래스 javadoc을 ORDER-AC-01~30 / 토스 모킹 명시로 갱신.

## AC ↔ 테스트 메서드 매핑

| AC | 테스트 메서드 | 상태 | 핵심 단언 |
| --- | --- | --- | --- |
| ORDER-AC-14 + 25 | `confirmPayment_withMatchingAmountAndTossDone_transitionsToPaidAndSellsProducts` | 갱신 | 토스 confirm 성공(DONE)+금액일치 시에만 PAID, `sellForOrder` 호출, `confirm(paymentKey, tossOrderId, totalAmount)` verify |
| ORDER-AC-15 | `confirmPayment_withMismatchedAmount_returns400WithoutCallingToss` | 갱신 | 요청 amount≠totalAmount → 400, `tossPaymentClient.confirm(...)` **never**, 미전이 |
| ORDER-AC-16 | `confirmPayment_onExpiredReservation_expiresAndReturnsGoneWithoutCallingToss` | 갱신 | 만료 → EXPIRED+release+410, 토스 **never**, sell never |
| ORDER-AC-17 + 30 | `confirmPayment_whenAlreadyPaid_isIdempotentAndDoesNotCallToss` | 갱신 | 이미 PAID → 동일 응답 멱등, `confirm(...)` **never**, sell never |
| ORDER-AC-26 | `confirmPayment_whenTossConfirmFails_keepsPendingAndDoesNotSell` | 신규 | confirm이 `TossPaymentException` → PENDING 유지·sell never·release never (상품 RESERVED 유지). 예외 전파(advice가 400 매핑) |
| ORDER-AC-27 | `confirmPayment_whenTossAmountMismatch_returns400AndDoesNotTransition` | 신규 | 토스 응답 amount≠totalAmount(3자 불일치) → 400, PENDING 유지, sell never |
| ORDER-AC-21 | `cancel_pendingOrder_transitionsToCanceledAndReleasesReservation` | 갱신 | PENDING 취소 → CANCELED+release, `tossPaymentClient.cancel(...)` **never** |
| ORDER-AC-22 + 28 | `cancel_paidOrder_callsTossCancelThenTransitionsToRefundedAndRestoresProduct` | 갱신 | PAID 취소 → 토스 cancel 성공 후 REFUNDED+`restoreSoldForOrder`, `cancel(paymentKey, reason)` verify |
| ORDER-AC-29 | `cancel_paidOrder_whenTossCancelFails_keepsPaidAndDoesNotRestore` | 신규 | 토스 cancel `TossPaymentException` → PAID 유지·restore never·release never. 예외 전파(advice가 400 매핑) |

## 미커버 / 참고

- 토스 예외 → HTTP 400 매핑은 `OrderRestControllerAdvice` 책임으로 서비스 단위테스트 범위 밖. 본 테스트는 `TossPaymentException` 전파를 단언한다. advice 매핑 검증은 컨트롤러/통합 테스트(qa-verifier 영역) 권장.
- `TossPaymentRestClient`(실제 RestClient 구현)의 토스 에러→예외 매핑 단위테스트는 본 범위(OrderService) 밖. 필요 시 별도 백로그.
- C-1 회귀(ORDER-AC-01~13, 18~20, 24, 23)는 토스 무관으로 변경 없음(AC-21만 toss-never 보강).
