# 01 — spec-author 구현 계획: 주문/주문내역 C-1

설계: `_workspace/00_design.md` (= `docs/superpowers/specs/2026-06-12-order-c1-design.md`)
AC 단일 출처: `docs/order/PRD.md`(ORDER-AC-01~24), `docs/cart/PRD.md`(CART-AC 갱신).
범위: cart 락 마이그레이션 + 신규 `order` 도메인(생성2/내부confirm/취소/목록/상세/lazy만료). 결제 실연동·환불 API·프론트 위젯은 C-2.

---

## 0. 발견한 전제·모순 (임의 결정하지 않음 — 리더 판단 필요 항목 표시)

1. **product 도메인 신규 메서드 필요(결정 필요 아님, 단 product AC는 내가 만들지 않음).**
   현재 `Product`에는 `reserve()`(ACTIVE→RESERVED), `releaseReservation()`(RESERVED→ACTIVE)만 있고
   - `SOLD_OUT` 전이 메서드(`sell()`/`markSoldOut()`: RESERVED→SOLD_OUT)와
   - 환불 복구(`SOLD_OUT→ACTIVE`)가 **없다**.
   `releaseReservation()`은 `RESERVED`에서만 동작하므로 환불(PAID 취소) 시 SOLD_OUT 복구에 쓸 수 없다.
   → product 도메인에 전이 메서드 2개 추가가 필요하다. 이는 product 동작 변경이므로 **product PRD에 AC 추가가 동반되어야 한다**(예: `PRODUCT-AC-xx` RESERVED→SOLD_OUT, SOLD_OUT→ACTIVE 복구). 본 spec 범위상 order AC만 작성했으니, schema-doc-keeper/test-author가 product PRD AC 추가를 함께 처리하도록 위임한다. **order는 이 전이를 `ProductService`의 공개 예약 API를 통해서만 호출**한다(엔티티 직접 조작 금지).

2. **cart "만료 없는 보관소" 결정(되돌릴 수 있는 결정).**
   설계 §0은 카트 `expiresAt`/20분 만료/EXPIRED 제거를 명시하되 "spec 리뷰에서 이견 있으면 카트 만료 유지로 조정 가능"이라 적었다. 본 계획은 설계대로 **카트 만료 제거** 안을 채택해 CART-AC 갱신안을 제시한다. 다만 `Cart` 엔티티의 `expiresAt` 컬럼/CartStatus.EXPIRED를 물리 제거할지(스키마 변경) 또는 컬럼 유지+로직만 비활성화할지는 스키마 영향이 크므로 schema-doc-keeper와 협의한다. 본 계획 기본안: **컬럼/enum 유지, 만료·락 로직만 제거**(스키마 무변경, 마이그레이션 리스크 최소화). 물리 제거를 원하면 리더 확인 후 전환.

3. 동일상품 중복주문 충돌 판정 기준: 설계는 "다른 PENDING/PAID 주문에 잡혀 있으면 409". 구현은 `order_items` ⋈ `orders(status IN (PENDING,PAID))`로 productId 점유를 조회(네이티브). 상품 상태(RESERVED/SOLD_OUT)와 이중 가드가 되지만 **주문 점유를 1차 기준**으로 삼는다(상품 상태만으로는 cart 잔재와 구분 불가하던 과거 결합을 끊기 위함).

---

## 1. cart 락 마이그레이션 (reserve 제거 범위)

### 코드 변경 (backend-implementer)

`CartService`에서 제거/수정:
- `addProduct(...)`: `validateProductAvailable`/`assertProductNotLockedByOtherCart`/`product.reserve()` 호출 제거. 담기는 순수 보관 — 존재하는 상품을 카트에 추가만 한다. (상품 404 검증은 유지: 없는 상품은 담을 수 없음.)
- `deleteCart`/`deleteProduct`/`expireOldCarts`: `releaseProductReservations(...)` 호출 제거(담기가 예약하지 않으므로 해제할 것이 없음).
- `expireOldCarts(now)` 및 그 호출(`getCart`/`addProduct` 진입부) 제거. `lockUntil`/`CART_LOCK_DURATION`/`extendLock`/`isActiveAt` 만료 경로 제거.
- `assertProductNotLockedByOtherCart`, `releaseProductReservations` 메서드 삭제.
- `resolveActiveCartForRead`/`resolveCartForAdd`: "만료 여부" 필터(`isActiveAt`) 제거 → `status=ACTIVE`만으로 활성 카트 결정.
- `ProductRepository` 의존: 담기 경로에서 상품 상태 검증/예약을 더 이상 하지 않으므로 존재 검증용으로만 유지(또는 `existsById`로 축소). RESERVED/release 사용처 제거.

`Cart` 엔티티: 기본안(전제 2)은 `expiresAt`/`extendLock`/`expire`/`isActiveAt`/CartStatus.EXPIRED **유지하되 미사용**으로 둔다(스키마 무변경). 물리 제거 전환 시 schema-doc-keeper가 DDL/엔티티/테스트 동시 변경.

게스트 경로(`getGuestCart`/`addGuestProduct` 등)도 동일 원칙. 병합(`CartMergeService`)의 "상품 RESERVED 유지/락 연장" 문구는 의미를 잃으므로 단순 이동(중복 1개 유지)만 남긴다.

### CART-AC 갱신안 (변경 후 문구 — schema-doc-keeper/test-author와 협업해 표 반영)

원칙: **담기는 예약하지 않는다 / 카트는 만료 없는 보관소 / 상품 가용성은 ProductStatus로만**.

| ID | 처리 | 변경 후 문구안 |
| --- | --- | --- |
| CART-AC-03 | 삭제 또는 완화 | (담기 가용성 검증 제거) → 삭제. 비가용 상품 차단은 주문 시점(ORDER-AC-06)으로 이동. |
| CART-AC-07 | 삭제 | (타 카트 락 충돌 제거) → 삭제. 동시 점유 차단은 주문 시점(ORDER-AC-08)으로 이동. |
| CART-AC-08 | 수정 | "추가에 성공하면 `cart_product`를 생성한다(상품 상태는 바꾸지 않는다 — 담기는 예약하지 않음)" |
| CART-AC-09 | 삭제 | (`expiresAt` 연장 제거) → 삭제. |
| CART-AC-10 | 수정 | "장바구니 삭제 시 상태를 `DELETED`로 바꾸고 담긴 항목을 제거한다(상품 상태는 그대로)" |
| CART-AC-11 | 수정 | "장바구니 상품 삭제 시 해당 `cart_product`를 제거한다(상품 상태는 그대로)" |
| CART-AC-12 | 삭제 | (만료 진입 시 예약 해제 제거) → 삭제. 카트는 만료되지 않는다. |
| CART-AC-13 | 수정 | "`cartId=0`으로 조회하면 구매자의 최신 활성(`ACTIVE`) 장바구니를 반환한다(만료/락 연장 없음)" |
| CART-AC-15 | 수정 | "`Guest-Token` 없이 게스트가 담기를 요청하면 게스트 카트(`buyerId=null`, `guestToken`)를 생성하고 `cart_product`를 추가하며 발급된 `guestToken`을 응답으로 반환한다(상품 상태 불변)" |
| CART-AC-17 | 삭제 | (게스트 카트 만료 제거) → 삭제. |
| CART-AC-18 | 삭제 | (타 카트 락 충돌, 게스트) → 삭제. |
| CART-AC-21 | 수정 | "병합 시 회원 활성 카트가 있으면 게스트 항목을 회원 카트로 이동하되 중복 상품은 1개만 유지하고 게스트 카트는 `DELETED`(또는 종결)로 만든다(상품 상태/락 언급 제거)" |
| CART-AC-04/05/06/14/16/19/20/22 | 유지 | 만료·락 무관 항목은 그대로(단 CART-AC-04/05/16의 "활성" 정의에서 `expiresAt` 의존 제거). |

cart PRD 본문 갱신: 목표/모델/동작 규칙에서 "20분 예약 락", "expiresAt 연장", "만료 청소", "타 장바구니 락 충돌", "예약 전이/해제" 문단을 제거하고 "담기는 순수 보관, 예약은 주문 시점(order 도메인)" 으로 교체. ADR-001/002의 락 관련 결정은 "order로 이전됨" 주석을 달거나 order ADR로 링크.

매핑: 위 갱신 ↔ `CartServiceTest`/`CartMergeServiceTest` 수정(test-author). 삭제 AC에 대응하던 테스트 제거, 수정 AC는 상품 상태 단언 제거.

---

## 2. order 도메인 구현 (com.woobeee.artmarketplace.order)

### 2.1 entity / enum

- `entity/OrderStatus`: `PENDING, PAID, CANCELED, REFUNDED, EXPIRED`.
- `entity/Order`: 필드 = PRD 모델. 정적 팩토리 `create(buyerId, addressSnapshot, items합계, tossOrderId, reservationExpiresAt)`; 전이 메서드 `pay(paymentKey, paidAt)`, `cancel()`(PENDING→CANCELED), `refund()`(PAID→REFUNDED), `expire()`(PENDING→EXPIRED). 불변식: 잘못된 상태 전이는 `IllegalStateException`(서비스에서 409로 변환). `isExpiredAt(now)` = `status==PENDING && now>reservationExpiresAt`.
- `entity/OrderItem`: `create(orderId, productId, productName, price, quantity=1)`.
- 배송지 스냅샷은 `Order`의 5개 컬럼으로 평면 보관(별도 임베디드도 가능, 단 product/auth 엔티티 침투 금지).

### 2.2 repository (네이티브 정렬 조인)

- `OrderRepository extends JpaRepository<Order,Long>`:
  - 파생: `findByIdAndBuyerId(Long, Long)`(소유자 단건), `findByBuyerIdAndStatus(...)`.
  - 네이티브: `findExpiredPendingIds(now)` (PENDING & reservation_expires_at < now), 중복 점유 검사 `existsActiveOrderForProducts(productIds)` — `order_items oi JOIN orders o ON oi.order_id=o.id WHERE o.status IN ('PENDING','PAID') AND oi.product_id IN (:ids)`(바인딩 파라미터, N+1 없음).
  - 목록: `findByBuyerIdOrderByCreatedAtDesc(buyerId)` 후 항목 배치 IN 조회, 또는 단일 네이티브 조인으로 (order, item) 평면 행을 받아 서비스에서 그룹핑(N+1 금지).
- `OrderItemRepository extends JpaRepository<OrderItem,Long>`:
  - 파생: `findByOrderId(Long)`, 네이티브/파생 `findByOrderIdIn(Collection)`(목록 배치 로딩), `deleteByOrderId`.

### 2.3 service — `OrderService` 공개 메서드 시그니처와 책임

의존(생성자 주입, 전부 **서비스/리포지토리 경유**): `OrderRepository`, `OrderItemRepository`, `BuyerRepository`(존재·활성), `CartService`(활성 카트 항목 읽기/비우기 공개 메서드), `ProductService`(가격·상태 조회 + reserve/sell/release 예약 API), `AddressService`(`get(BUYER,buyerId,addressId)`), `TokenGenerator`(tossOrderId 발급).

```
@Transactional OrderResponse createFromCart(Long buyerId, CreateOrderRequest req)   // body: addressId
@Transactional OrderResponse createDirect(Long buyerId, DirectOrderRequest req)     // body: productId, addressId
@Transactional OrderResponse confirmPayment(Long buyerId, Long orderId, PaymentConfirmRequest req) // body: paymentKey, amount
@Transactional(readOnly=true) List<OrderResponse> list(Long buyerId)
@Transactional(readOnly=true) OrderResponse get(Long buyerId, Long orderId)
@Transactional OrderResponse cancel(Long buyerId, Long orderId)
private void expireIfNeeded(Order order, LocalDateTime now)   // lazy 만료 공용
```

책임:
- **createFromCart**: `validateBuyer`(404) → `cartService`로 활성 카트 항목 productId 목록 조회(비면 400) → 공통 생성 → 성공 시 `cartService`로 카트 비우기.
- **createDirect**: `validateBuyer` → 단일 productId로 공통 생성(카트 미접촉).
- **공통 생성 로직**(private `placeOrder(buyerId, productIds, addressId)`):
  1. 각 productId의 상품 가용성 검증(ProductService): ACTIVE 아니면 400.
  2. `orderRepository.existsActiveOrderForProducts(productIds)` → true면 409.
  3. `addressService.get(BUYER, buyerId, addressId)` → 404 시 그대로 전파(스냅샷 복사).
  4. 각 상품 `ProductService.reserve(productId)`(ACTIVE→RESERVED).
  5. `totalAmount` = 상품가 합(서버 계산), `tossOrderId=tokenGenerator.nextToken()`, `reservationExpiresAt=now+20분`.
  6. `Order`(PENDING) + `OrderItem`(스냅샷, qty=1) 저장 → 응답.
- **confirmPayment**: 소유자 단건 조회(404) → `expireIfNeeded`(만료면 EXPIRED+상품 release 후 409) → 이미 PAID면 멱등 반환 → `amount != totalAmount`면 400 → `order.pay(paymentKey, now)` + 각 상품 `ProductService.sell(productId)`(RESERVED→SOLD_OUT).
- **list**: `validateBuyer` → 주문 최신순 조회 + 항목 배치 로딩(N+1 없음). 각 주문 `expireIfNeeded`(만료 반영). 응답 매핑.
- **get**: 소유자 단건 조회(404) → `expireIfNeeded` → 응답.
- **cancel**: 소유자 단건 조회(404) → `expireIfNeeded` → 상태별: PENDING→`cancel()`+상품 release; PAID→`refund()`+상품 `ProductService.restoreFromSold`(SOLD_OUT→ACTIVE); 종결상태면 409.
- **expireIfNeeded**: `isExpiredAt(now)`면 `order.expire()`+각 상품 release.

상수: `ORDER_RESERVATION_DURATION = Duration.ofMinutes(20)`.

### 2.4 controller — `OrderController`

- `@RestController @RequestMapping("/api/buyers/{buyerId}/orders")`.
- `POST /` → createFromCart, `POST /direct` → createDirect, `POST /{orderId}/payments/confirm` → confirmPayment, `GET /` → list, `GET /{orderId}` → get, `POST /{orderId}/cancel` → cancel.
- 응답은 도메인 `ApiResponse<T>` 래핑(cart/product 패턴 따름).

### 2.5 DTO (api/request, api/response)

- request: `CreateOrderRequest(Long addressId)`, `DirectOrderRequest(Long productId, Long addressId)`, `PaymentConfirmRequest(String paymentKey, BigDecimal amount)`. Bean Validation(@NotNull/@Positive)으로 400 일관 처리.
- response: `OrderResponse(id, status, recipient.../address snapshot, totalAmount, tossOrderId, tossPaymentKey, reservationExpiresAt, paidAt, createdAt, updatedAt, List<OrderItemResponse> items)`, `OrderItemResponse(id, productId, productName, price, quantity)`.

### 2.6 exception — `OrderRestControllerAdvice`

- `ResponseStatusException` 전파(404/400/409/410)를 도메인 advice로 일관 응답. Validation 실패 400.

---

## 3. 도메인 경계 디커플링 방식

| 협력 | 호출 방식 | 비고 |
| --- | --- | --- |
| order → product (가격/가용성 조회, reserve/sell/release/restore) | **`ProductService` 공개 메서드** | product에 예약 API 신설 필요(전제 1). 결합도 우려 시 reserve/sell/release를 `ApplicationEvent`(order 발행 → product 리스너)로 단방향화 가능. 단, 생성 시 가격/가용성은 동기 조회가 필요하므로 최소한 read는 서비스 직접 호출. |
| order → cart (활성 카트 항목 읽기, 비우기) | **`CartService` 공개 메서드** | 필요 시 `CartService`에 `getActiveCartProductIds(buyerId)`, `clearActiveCart(buyerId)` 추가(cart 도메인 내부 구현). order는 `CartProduct` 직접 접근 금지. |
| order → auth (배송지 스냅샷) | **`AddressService.get(BUYER, buyerId, addressId)`** → `AddressResponse` | 이미 소유자 검증·404 포함. `Address` 엔티티 미접근. |
| order → auth (buyer 활성) | `BuyerRepository.findById().filter(isActive)` | cart와 동일 패턴. |

원칙: `order` 패키지가 타 도메인 **엔티티**를 import 하지 않는다(DTO/서비스 인터페이스만). 신규 도메인 간 의존은 order→{product,cart,auth} 단방향만 생긴다(역방향 금지).

---

## 4. 단계별 구현 순서 ↔ ORDER-AC 매핑

| 단계 | 산출물 | 의존 | 커버 AC | 완료 판정 기준 |
| --- | --- | --- | --- | --- |
| S1 | product 예약 API 확장(reserve 유지 + `sell` RESERVED→SOLD_OUT, `restoreFromSold` SOLD_OUT→ACTIVE) + product PRD AC 추가 | product | (PRODUCT-AC 신규) | 컴파일 + product 전이 테스트 통과 |
| S2 | cart 마이그레이션(§1): 담기 비예약·만료 제거 + CART-AC 갱신 | cart | CART-AC(갱신) | `CartServiceTest`/`CartMergeServiceTest` 갱신 통과, 담기 시 상품 상태 불변 |
| S3 | order entity/enum + repository(네이티브 조인/만료/중복점유) | S1 | — | SchemaValidationTest 통과(orders/order_items DDL 추가 후), 리포지토리 슬라이스 테스트 |
| S4 | OrderService 생성 2경로(`placeOrder`/createFromCart/createDirect) | S1,S2,S3, AddressService, CartService | 01,02,03,04,05,06,07,08,09,10,11,12,13 | `OrderServiceTest` 생성 케이스 통과 |
| S5 | OrderService confirmPayment(내부 전이) | S4 | 14,15,16,17 | 금액검증·만료·멱등·SOLD_OUT 전이 테스트 통과 |
| S6 | OrderService list/get + lazy 만료 | S4 | 18,19,20,24 | 목록 N+1 없음(쿼리 카운트), 소유자 404, 만료 반영 |
| S7 | OrderService cancel(PENDING→CANCELED / PAID→REFUNDED + 상품복구) | S5,S6 | 21,22,23,24 | 취소 전이 + 상품 ACTIVE 복구 테스트 통과 |
| S8 | OrderController + DTO + OrderRestControllerAdvice | S4~S7 | 01,11,15,20,23 (HTTP 코드) | 컨트롤러/통합 테스트, 400/404/409 응답 매핑 |
| S9 | 문서/스키마 동기화(`_ddl.sql` orders/order_items, ARCHITECTURE, order ADR, cart PRD 본문) | S2,S3 | — | `./mvnw test -D...=validate` 통과 |
| S10 | 프론트(/checkout, /mypage/orders) — 별도 담당 | S8 | — | `cd front && npm run build` 통과(C-1 범위) |

전 단계 공통 검증:
```
./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate
cd front && npm run build
```

## 5. 스키마 변경 항목 (schema-doc-keeper 처리 대상)

- 신규 테이블 `orders`(필드: id, buyer_id, status, recipient_name, phone_number, zipcode, address1, address2, total_amount NUMERIC(19,2), toss_order_id UNIQUE, toss_payment_key NULL, reservation_expires_at, paid_at NULL, created_at, updated_at).
- 신규 테이블 `order_items`(id, order_id FK, product_id, product_name, price NUMERIC(19,2), quantity).
- `docs/_ddl.sql`에 DDL 추가, `SchemaValidationTest`로 JPA↔PG 정합성 검증.
- cart: 기본안은 스키마 무변경(전제 2). 물리 제거 전환 시 `cart.expires_at`/`CartStatus.EXPIRED` 제거 DDL 별도 등록 — **리더 승인 필요**.
