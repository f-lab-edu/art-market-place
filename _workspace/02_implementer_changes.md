# 02 — backend-implementer 변경 내역: 주문/주문내역 C-1

설계: `_workspace/00_design.md` · 계획: `_workspace/01_spec-author_plan.md`
범위: cart 락 마이그레이션(S2) + product 전이 메서드(S1) + 신규 order 도메인(S3~S8).
검증: `./mvnw -o compile -Dmaven.compiler.release=21` → **BUILD SUCCESS**(로컬 JDK 21, 프로젝트 타깃 25). 전체 `mvnw test ...validate` + front build는 qa-verifier 담당. order 엔티티 추가로 `orders`/`order_items` DDL이 `_ddl.sql`에 필요(schema-doc-keeper).

---

## 1. 추가된 파일 (신규 order 도메인)

```
order/api/ApiResponse.java
order/api/request/CreateOrderRequest.java          (addressId; @NotNull)
order/api/request/DirectOrderRequest.java          (productId, addressId; @NotNull)
order/api/request/PaymentConfirmRequest.java       (paymentKey @NotNull, amount @NotNull/@Positive)
order/api/response/OrderResponse.java
order/api/response/OrderItemResponse.java
order/entity/Order.java
order/entity/OrderItem.java
order/entity/OrderStatus.java                       (PENDING, PAID, CANCELED, REFUNDED, EXPIRED)
order/repository/OrderRepository.java
order/repository/OrderItemRepository.java
order/service/OrderService.java
order/controller/OrderController.java
order/exception/OrderRestControllerAdvice.java
```

## 2. 수정된 파일

- `product/entity/Product.java`: `sell()`(RESERVED→SOLD_OUT, 위반 시 IllegalStateException), `restoreFromSold()`(SOLD_OUT→ACTIVE, 멱등) 추가. 기존 reserve()/releaseReservation() 스타일 일관.
- `product/service/ProductService.java`: order용 공개 API 추가 —
  `getActivePriceForOrder(productId)`(ACTIVE 검증+가격, readOnly), `getProductName(productId)`(readOnly),
  `reserveForOrder`, `sellForOrder`, `releaseForOrder`(멱등), `restoreSoldForOrder`(멱등). 전부 호출 트랜잭션에 합류(기본 전파)해 주문과 원자적으로 롤백. `import java.math.BigDecimal` 추가.
- `cart/service/CartService.java`: **전면 재작성** — 락/예약/만료 제거(아래 §3). order용 공개 메서드 `getActiveCartProductIds(buyerId)`, `clearActiveCart(buyerId)` 추가.
- `cart/entity/Cart.java`: `create(buyerId)`/`createForGuest(token)` 시그니처에서 `expiresAt` 인자 제거(생성 시 먼 미래값 `9999-12-31`로 NOT NULL 충족). `isActiveAt`/`extendLock` 제거, `touch()` 추가. `expire()`/`delete()`/`assignToBuyer()` 유지.
- `cart/service/CartMergeService.java`: 락 연장(`extendLock`)/`CART_LOCK_DURATION` 제거 → `memberCart.touch()`, `guestCart.delete()`(EXPIRED 대신 DELETED, CART-AC-21 안). 중복행 제거 시 상품 상태 미변경.

> `CartRepository`의 `findByStatusAndExpiresAtBefore`/`findByIdInAndStatusAndExpiresAtAfter`, `CartProductRepository`의 `findByCartIdIn`/`findByProductId`는 이제 main에서 미사용(컴파일 무해). 물리 정리 여부는 schema-doc-keeper/리더 판단에 위임.

## 3. cart 변경점 (락 마이그레이션)

- `addProduct`/`addGuestProduct`: `product.reserve()`·가용성 검증·`assertProductNotLockedByOtherCart` **모두 제거**. 담기는 순수 보관(중복은 무시, 없는 상품도 더 이상 차단하지 않음 — ProductRepository 의존 자체를 제거). 가용성 차단은 주문 시점(ORDER-AC)으로 이동.
- 만료 경로 전체 제거: `expireOldCarts`, `releaseProductReservations`, `lockUntil`, `CART_LOCK_DURATION`, `isActiveAt` 필터 → 활성 카트는 `status=ACTIVE`만으로 결정.
- 스키마 무변경: `cart.expires_at` 컬럼 / `CartStatus.EXPIRED` 유지(미사용). 물리 제거는 리더 승인 필요(전제 2).
- **CartService가 ProductRepository에 더 이상 의존하지 않음**(생성자에서 제거). cart→product 결합 1건 소멸.

## 4. product 변경점

- 전이 메서드 2개 추가(§2). **product 동작 변경 → product PRD에 AC 추가 필요**(예: RESERVED→SOLD_OUT, SOLD_OUT→ACTIVE 복구). schema-doc-keeper/test-author 처리 위임.

## 5. OrderService 공개 시그니처

```
@Transactional            OrderResponse createFromCart(Long buyerId, CreateOrderRequest req)
@Transactional            OrderResponse createDirect(Long buyerId, DirectOrderRequest req)
@Transactional            OrderResponse confirmPayment(Long buyerId, Long orderId, PaymentConfirmRequest req)
@Transactional(readOnly)   List<OrderResponse> list(Long buyerId)
@Transactional            OrderResponse get(Long buyerId, Long orderId)        // lazy 만료 반영
@Transactional            OrderResponse cancel(Long buyerId, Long orderId)
private                    OrderResponse placeOrder(buyerId, productIds, addressId)  // 공통 생성
private void               expireIfNeeded(order, items, now)
```

의존(전부 서비스/리포지토리 경유): OrderRepository, OrderItemRepository, BuyerRepository, CartService, ProductService, AddressService, TokenGenerator. 상수 `ORDER_RESERVATION_DURATION=20분`.

## 6. 새 엔드포인트 (`/api/buyers/{buyerId}/orders`)

| 메서드 | 경로 | 동작 | 성공코드 |
| --- | --- | --- | --- |
| POST | `/` | 장바구니 주문 생성(성공 시 카트 비움) | 201 |
| POST | `/direct` | 바로 주문(단일 productId) | 201 |
| POST | `/{orderId}/payments/confirm` | 내부 결제 승인(PENDING→PAID, 상품 SOLD_OUT) | 200 |
| GET | `/` | 주문 목록(최신순, 항목 포함, IN 배치) | 200 |
| GET | `/{orderId}` | 주문 상세(lazy 만료 반영) | 200 |
| POST | `/{orderId}/cancel` | PENDING→CANCELED(해제) / PAID→REFUNDED(상품 복구) | 200 |

응답은 order 도메인 `ApiResponse<T>` 래핑. 오류는 `OrderRestControllerAdvice`: 404(미존재/소유자불일치/상품·배송지 미존재), 400(가용성·금액불일치·검증실패), 409(중복점유·잘못된 상태전이), 410(예약 만료).

## 7. 도메인 경계 / 이벤트

- order → product: `ProductService` 공개 메서드만(엔티티 직접 접근 없음).
- order → cart: `CartService.getActiveCartProductIds` / `clearActiveCart`만(CartProduct 미접근).
- order → auth: `AddressService.get(BUYER,...)`(배송지 스냅샷), `BuyerRepository.findById().filter(isActive)`(buyer 활성).
- **신규 ApplicationEvent 없음.** 상품 전이는 동기 서비스 호출로 트랜잭션 원자성 확보(가격/가용성 동기 조회가 필요해 read는 직접 호출). 결합도 우려 시 reserve/sell/release/restore를 추후 이벤트화 가능(설계 §3 명시) — C-1에서는 미적용.
- order 패키지는 타 도메인 **엔티티**를 import하지 않음(DTO/서비스만). order→{product,cart,auth} 단방향.

## 8. ORDER-AC 충족 매핑 (구현 기준)

| AC | 구현 위치 / 처리 |
| --- | --- |
| 01 장바구니 주문 생성 | `createFromCart` → `placeOrder`; 201 |
| 02 바로 주문 생성 | `createDirect` → `placeOrder`(카트 미접촉) |
| 03 buyer 미존재/비활성 404 | `validateBuyer` |
| 04 카트 빈 상태 400 | `createFromCart`("Cart is empty") |
| 05 금액 서버 계산 | `placeOrder` totalAmount = 상품가 합 |
| 06 상품 비가용 400 | `getActivePriceForOrder`(ACTIVE 아니면 400) |
| 07 배송지 스냅샷 | `AddressService.get` → Order 5컬럼 복사 |
| 08 동일상품 타주문 점유 409 | `existsActiveOrderForProducts`(네이티브, IN) |
| 09 상품 RESERVED 전이 | `reserveForOrder` (ACTIVE→RESERVED) |
| 10 reservationExpiresAt=+20분 | `placeOrder` |
| 11 tossOrderId 발급/고유 | `tokenGenerator.nextToken()` + `uk_orders_toss_order_id` |
| 12 성공 시 카트 비움 | `clearActiveCart`(항목 삭제 + DELETED) |
| 13 배송지 미존재 404 | `AddressService.get` 전파 |
| 14 금액 일치 검증 400 | `confirmPayment` totalAmount.compareTo |
| 15 PENDING→PAID + SOLD_OUT | `order.pay` + `sellForOrder` |
| 16 멱등(이미 PAID) | `confirmPayment` PAID면 그대로 반환 |
| 17 만료 예약 결제 거부 410 | `expireIfNeeded` 후 EXPIRED면 410 |
| 18 목록 최신순+항목(N+1 없음) | `findByBuyerIdOrderByCreatedAtDescIdDesc` + `findByOrderIdIn...`(IN 배치) |
| 19 상세 조회 | `get` |
| 20 소유자불일치/미존재 404 | `findOwnedOrThrow` |
| 21 PENDING 취소→CANCELED+해제 | `cancel` PENDING → `order.cancel` + `releaseForOrder` |
| 22 PAID 취소→REFUNDED+상품복구 | `cancel` PAID → `order.refund` + `restoreSoldForOrder`(SOLD_OUT→ACTIVE) |
| 23 종결상태 취소 409 | `cancel` default → 409 |
| 24 lazy 만료(PENDING 20분 경과→EXPIRED+해제) | `expireIfNeeded`(get/list/confirm/cancel 진입부) |

## 9. test-author / schema-doc-keeper 인계 사항

- **테스트 컴파일 깨짐(예상)**: `CartServiceTest`, `CartMergeServiceTest`가 제거된 API(`Cart.create(buyerId, expiresAt)`, `extendLock`, `isActiveAt`, 만료/락 단언)를 참조 → CART-AC 갱신안(계획 §1 표)대로 수정 필요. `ProductServiceTest`는 `reserve()`만 사용해 영향 없음.
- **스키마**: `orders`(toss_order_id UNIQUE, total_amount NUMERIC(19,2), buyer_id index 등) / `order_items`(order_id·product_id index, price NUMERIC(19,2), quantity) DDL을 `_ddl.sql`에 추가 → `SchemaValidationTest` 정합성 확보. 엔티티 컬럼명/제약은 위 엔티티 파일 기준.
- **product PRD AC**: 전이 메서드 2개에 대한 AC 추가 필요(§4).
