# 03 — test-author 커버리지: 주문 C-1 + cart 락 마이그레이션

AC 단일 출처: `docs/order/PRD.md`(ORDER-AC-01~24), `docs/cart/PRD.md`(갱신된 CART-AC).
검증: `./mvnw -o test-compile -Dmaven.compiler.release=21` → **test-compile 성공**(로컬 JDK 21, 프로젝트 타깃 25).
전체 테스트 실행(`mvnw test ...=validate`)은 qa-verifier 담당.

---

## 1. 작성/수정/삭제 요약

| 파일 | 처리 | 비고 |
| --- | --- | --- |
| `src/test/.../order/service/OrderServiceTest.java` | **신규 작성** | Mockito, CartServiceTest 스타일. ORDER-AC-01~24 커버(24개 AC, 23개 테스트 메서드). |
| `src/test/.../cart/service/CartServiceTest.java` | **이미 갱신됨(검증만)** | 새 시그니처(`Cart.create(buyerId)`, `touch()`, ProductRepository 의존 제거)에 맞춰 이미 재작성된 상태로 컴파일 통과. 추가 수정 불필요. |
| `src/test/.../cart/service/CartMergeServiceTest.java` | **이미 갱신됨(검증만)** | `extendLock`/`CART_LOCK_DURATION` 제거, 종결 게스트 카트 DELETED, 상품 상태 미변경에 맞춰 이미 재작성된 상태로 컴파일 통과. 추가 수정 불필요. |

> 중단된 이전 시도가 "산출물 없음"으로 인계됐으나, 실제로는 두 cart 테스트 파일이 갱신된 시그니처/AC에 맞게 이미 재작성돼 있었다. 현재 main 시그니처(`CartRepository.findByStatusAndExpiresAtBefore` 미사용이지만 잔존, `CartProduct.assignToBuyerAndCart`/`createForGuest` 존재) 기준으로 둘 다 컴파일·의도 정합 확인. 별도 삭제/수정 없이 그대로 유효. 누락된 산출물은 `OrderServiceTest`뿐이라 그것만 신규 작성했다.

### 삭제(=재작성으로 흡수)된 cart 테스트 의도

갱신된 CART-AC 표에서 삭제된 AC(`CART-AC-03/07/09/12/17/18` — 담기 가용성/타카트 락/expiresAt 연장/카트 만료)에 대응하던 예약·락·만료 단언은 현 cart 테스트 두 파일에 **존재하지 않는다**(이미 제거됨). 담기 시 상품 상태 불변·만료 청소 미수행은 `never()` 단언으로 대체되어 있다.

---

## 2. ORDER-AC ↔ 테스트 메서드 매핑 (`OrderServiceTest`)

| AC | 테스트 메서드 | 검증 초점 |
| --- | --- | --- |
| ORDER-AC-01 | `createFromCart_withInactiveBuyer_returns404`, `createFromCart_withMissingBuyer_returns404` | 비활성/미존재 buyer 404, 카트 미접근 |
| ORDER-AC-02 | `createFromCart_withAvailableItems_createsPendingOrderWithItems` | 항목별 OrderItem + PENDING 저장 |
| ORDER-AC-03 | `createFromCart_onSuccess_clearsActiveCart` | 성공 시 `clearActiveCart` 호출 |
| ORDER-AC-04 | `createFromCart_withEmptyCart_returns400` | 빈 카트 400, 저장/비우기 미수행 |
| ORDER-AC-05 | `createDirect_createsSingleItemOrderWithoutTouchingCart` | 단일 항목 PENDING, 카트 미접촉 |
| ORDER-AC-06 | `placeOrder_withUnavailableProduct_returns400` | 비가용 상품 400(ProductService 위임), 예약/저장 미진행 |
| ORDER-AC-07 | `placeOrder_reservesEachProductAndSetsExpiryTwentyMinutesAhead` | 각 상품 RESERVED 전이 + expiry=now+20분 |
| ORDER-AC-08 | `placeOrder_whenProductAlreadyHeldByAnotherOrder_returns409` | 타 PENDING/PAID 점유 409 |
| ORDER-AC-09 | `placeOrder_computesTotalAmountServerSideFromProductPrices` | totalAmount 서버 합산(BigDecimal compareTo) |
| ORDER-AC-10 | `placeOrder_copiesAddressSnapshotIntoOrder` | 배송지 5필드 스냅샷 복사 |
| ORDER-AC-11 | `placeOrder_withForeignOrMissingAddress_returns404` | 배송지 404 전파, 예약/저장 미진행 |
| ORDER-AC-12 | `createFromCart_withAvailableItems_createsPendingOrderWithItems` | OrderItem productName/price 스냅샷 + quantity=1 |
| ORDER-AC-13 | `placeOrder_issuesTossOrderId` | 고유 tossOrderId 발급(TokenGenerator) |
| ORDER-AC-14 | `confirmPayment_withMatchingAmount_transitionsToPaidAndSellsProducts` | PENDING→PAID, SOLD_OUT, paymentKey/paidAt |
| ORDER-AC-15 | `confirmPayment_withMismatchedAmount_returns400AndDoesNotTransition` | 금액 불일치 400, 상태 불변 |
| ORDER-AC-16 | `confirmPayment_onExpiredReservation_expiresAndReturnsGone` | 만료 결제 → EXPIRED + release + 410 |
| ORDER-AC-17 | `confirmPayment_whenAlreadyPaid_isIdempotent` | 이미 PAID 멱등, 중복 판매 없음 |
| ORDER-AC-18 | `list_returnsOrdersWithItemsBatchedById` | 최신순 + 항목 IN 배치(N+1 없음, 단건조회 never) |
| ORDER-AC-19 | `get_returnsOrderDetailWithItemsAndSnapshot` | 상세: 항목/스냅샷/금액/상태 |
| ORDER-AC-20 | `get_withForeignOrMissingOrder_returns404` | 소유자 불일치/미존재 404 |
| ORDER-AC-21 | `cancel_pendingOrder_transitionsToCanceledAndReleasesReservation` | PENDING→CANCELED + release |
| ORDER-AC-22 | `cancel_paidOrder_transitionsToRefundedAndRestoresProduct` | PAID→REFUNDED + restoreSold |
| ORDER-AC-23 | `cancel_alreadyTerminalOrder_returns409` | 종결 상태 취소 409 |
| ORDER-AC-24 | `get_onExpiredPendingOrder_lazilyExpiresAndReleasesReservation` | 접근 시 lazy EXPIRED + release |

전 24개 AC 커버. ORDER-AC-16은 PRD 본문이 `409`로 적었으나 구현(`OrderService.confirmPayment`)·implementer 매핑(§8 "410")·OrderRestControllerAdvice는 만료를 `410 GONE`으로 처리한다 → 테스트는 **구현 계약(410)** 기준으로 단언. (PRD 표 문구 ↔ 구현 불일치는 아래 보고 참조.)

---

## 3. CART-AC ↔ 테스트 매핑 (기존 파일, 변경 없음)

`CartServiceTest`: CART-AC-08(담기 비예약, 중복 무시 2케이스), 13, 14, 15, 16.
`CartMergeServiceTest`: CART-AC-19(2케이스), 20, 21, 22.

유지된 AC 중 `CART-AC-01/02/04/05/06/10/11`은 컨트롤러/통합 또는 별도 서비스 케이스 영역으로 현재 서비스 단위 테스트에는 1:1 메서드가 없으나(기존 범위 유지), 갱신 대상이던 08/10/11/13/15/21은 "상품 상태 불변·만료 없음" 의도로 정합. 삭제 AC(03/07/09/12/17/18) 단언 부재 확인.

---

## 4. 리더 / implementer 보고 사항 (구현 결함 의심 — 임의 수정 안 함)

1. **ORDER-AC-16 PRD 문구 ↔ 구현 코드 불일치(상태 코드).**
   - PRD `docs/order/PRD.md` ORDER-AC-16 본문: 만료 결제 시 **`409`**.
   - 구현 `OrderService.confirmPayment`: `HttpStatus.GONE`(**410**). implementer 변경 메모(§8) 및 advice도 410(예약 만료)로 일관.
   - 동작 규칙 문단(PRD)도 "예약 만료면 ... `409`"로 적혀 PRD 내부에서 표/규칙이 일관되게 409를 가리킨다.
   - 테스트는 구현 계약(410)을 단언했다. **PRD 표를 410으로 정정**하거나 구현을 409로 바꾸는 결정이 필요 → schema-doc-keeper/리더 판단. (CLAUDE.md상 "동작 변경 시 AC 표 먼저 갱신" 원칙에 따라 PRD 정정이 자연스러움.)

2. **cart 테스트가 미사용 잔존 메서드를 참조.**
   - `CartServiceTest.getCartWithZeroCartIdReturnsLatestActiveCart`가 `cartRepository.findByStatusAndExpiresAtBefore(...)`를 `never()`로 검증한다. 이 메서드는 main에서 미사용이지만 `CartRepository`에 잔존하므로 컴파일 OK. 물리 정리 시 이 단언도 함께 제거 필요(schema-doc-keeper 영역).
