# PRD — order (주문/주문내역, C-1)

`order` 도메인은 구매자(buyer)의 주문 생성(장바구니/바로주문 2경로), 결제 내부 상태 전이, 주문 내역 조회, 취소(환불 포함)와 주문 시점의 상품 예약 락(20분)을 담당한다.

- 베이스 경로: `/api/buyers/{buyerId}/orders`
- 코드: `com.woobeee.artmarketplace.order`
- 전역 맥락: [`../_global/PRD.md`](../_global/PRD.md)
- 설계(C-1): [`../superpowers/specs/2026-06-12-order-c1-design.md`](../superpowers/specs/2026-06-12-order-c1-design.md)
- 설계(C-2 토스 연동): [`../superpowers/specs/2026-06-12-order-c2-toss-design.md`](../superpowers/specs/2026-06-12-order-c2-toss-design.md)

## 범위

### C-1 (완료)

- 주문 도메인 신규 + 상품 예약 락의 cart → order 이전(마이그레이션).
- 결제는 내부 상태 전이까지(금액 검증·멱등·예약 만료 검증 후 `PENDING→PAID`).
- 취소는 상태 전이 + 예약/판매 해제까지.

### C-2 (토스 결제 실연동)

- 결제 승인을 토스 confirm API(`POST /v1/payments/confirm`) 실호출로 교체. **토스 confirm 성공 시에만** `PENDING→PAID` 전이. 금액 3자(요청·주문·토스응답) 일치 검증.
- `PAID` 취소 시 토스 cancel API(`POST /v1/payments/{paymentKey}/cancel`) 실호출 → 성공 시 `REFUNDED` + 상품 복구.
- 인증: Authorization `Basic Base64(secretKey + ":")`. 웹훅 미사용(동기 confirm).

## 목표

- 구매자가 장바구니 전체 또는 단일 상품(바로주문)으로 주문을 생성한다.
- 주문 생성 시점에 상품을 20분간 예약(`RESERVED`)해 동시 주문을 차단한다. 담기(cart)는 더 이상 예약하지 않는다.
- 금액은 서버가 상품가로 계산하며 클라이언트 값을 신뢰하지 않는다.
- 체크아웃에서 선택한 회원 배송지를 주문에 스냅샷 복사해, 이후 주소 변경/삭제와 무관하게 보존한다.
- 결제 성공 시 상품을 `SOLD_OUT`으로, 취소/환불/만료 시 상품을 `ACTIVE`로 복구한다.

## 모델

- `Order`: `id`, `buyerId`, `status`(`OrderStatus`), 배송지 스냅샷(`recipientName`, `phoneNumber`, `zipcode`, `address1`, `address2`), `totalAmount`(`BigDecimal`), `tossOrderId`(고유 문자열), `tossPaymentKey`(nullable), `reservationExpiresAt`, `paidAt`(nullable), `createdAt`, `updatedAt`.
- `OrderItem`: `id`, `orderId`, `productId`, 상품 스냅샷(`productName`, `price`), `quantity`(=1 고정, C-1).
- `OrderStatus`: `PENDING`(생성·예약중·결제대기) → `PAID`(결제 완료) / `CANCELED`(결제 전 취소) / `EXPIRED`(20분 미결제 lazy 만료). `PAID` → `REFUNDED`(결제 후 취소).
- 저장소: `OrderRepository`, `OrderItemRepository`. 목록/상세의 주문↔항목 조인은 **네이티브 SQL**(N+1 없이 IN 배치 또는 조인), PK/소유자 단건 조회는 Spring Data JPA 파생 메서드.
- 상태머신·락 이전 결정: [`adr/`](adr/) (주문 상태머신, cart→order 락 이전).

## 상태머신

```
                생성(2경로)
                    |
                    v
   ┌──────────  PENDING  ───────────┐
   │ confirm        │ cancel        │ lazy 만료(now>reservationExpiresAt)
   v                v                v
  PAID          CANCELED          EXPIRED
   │            (상품 ACTIVE)     (상품 ACTIVE)
   │ cancel
   v
 REFUNDED
 (상품 ACTIVE)
```

- 상품 전이 연동: 생성 `ACTIVE→RESERVED`(20분), 결제 성공 `RESERVED→SOLD_OUT`, 취소(PENDING)/환불(PAID)/만료(PENDING) `→ACTIVE`.

## 핵심 기능 (엔드포인트)

`{buyerId}` = 로그인 구매자 PK. 모든 경로는 buyer 전용이다.

| 기능 | 메서드 · 경로 | body |
| --- | --- | --- |
| 장바구니 주문 생성 | `POST /api/buyers/{buyerId}/orders` | `addressId` |
| 바로 주문 생성 | `POST /api/buyers/{buyerId}/orders/direct` | `productId`, `addressId` |
| 결제 승인(토스 confirm) | `POST /api/buyers/{buyerId}/orders/{orderId}/payments/confirm` | `paymentKey`, `amount` (토스 `orderId`는 주문의 `tossOrderId` 사용) |
| 주문 목록 조회 | `GET /api/buyers/{buyerId}/orders` | — (최신순, 항목 포함) |
| 주문 상세 조회 | `GET /api/buyers/{buyerId}/orders/{orderId}` | — |
| 주문 취소 | `POST /api/buyers/{buyerId}/orders/{orderId}/cancel` | — |

## 동작 규칙

### 공통

- **구매 주체는 buyer만.** 모든 엔드포인트는 `buyerId` 기준이며, buyer 존재·활성(`isActive`) 검증에 실패하면 `404`.
- **소유자 격리**: 다른 buyer 소유이거나 존재하지 않는 `orderId`를 조회/취소/결제하면 `404`(소유자 불일치 포함).
- **lazy 만료**: 주문 접근(목록/상세/취소/결제) 진입 시 `status=PENDING` 이고 `now > reservationExpiresAt`인 주문을 `EXPIRED`로 전이하고 해당 상품 예약을 `ACTIVE`로 해제한다(별도 스케줄러 없음, cart 만료 패턴 차용).

### 주문 생성 (2경로 공통)

- **장바구니 주문**: 현재 활성 카트 항목 전체로 주문 생성. 비어 있으면 `400`. 성공 시 카트를 비운다(항목 제거).
- **바로 주문**: 요청 `productId` 단일 항목으로 즉시 주문 생성(카트 비우지 않음).
- 각 상품이 `ACTIVE` 가용 상태가 아니면 `400`(not available).
- 동일 상품이 다른 `PENDING`/`PAID` 주문에 이미 잡혀 있으면 `409 Conflict`(중복 주문 차단).
- 배송지는 본인 소유(`ownerType=BUYER`, `ownerId=buyerId`)를 조회해 스냅샷 복사. 본인 소유가 아니거나 없으면 `404`.
- 상품을 `RESERVED`로 전이(`ACTIVE→RESERVED`), `tossOrderId` 발급(고유 문자열), `totalAmount`는 항목 상품가 합으로 **서버 계산**, `reservationExpiresAt = now + 20분`, `OrderItem`에 상품 스냅샷(`productName`, `price`) 기록. 초기 상태 `PENDING`.

### 결제 승인 (C-2 토스 confirm 연동)

- `PENDING` 주문에만 적용. 예약 만료(`now > reservationExpiresAt`)면 먼저 lazy 만료 처리되어 `410 Gone`(만료된 주문 결제 불가)를 반환한다.
- **금액 3자 일치 검증**: 요청 `amount` ↔ 주문 `totalAmount` ↔ 토스 응답 `amount`가 모두 일치해야 한다. 요청 `amount`가 `totalAmount`와 다르면 토스 호출 전에 `400`(금액 불일치). 토스 호출 후 응답 `amount`가 `totalAmount`와 다르면 `400`(토스 응답 금액 불일치)로 거부하고 전이하지 않는다.
- **토스 confirm 호출**: 금액 사전 검증 통과 시 `POST /v1/payments/confirm`을 `{ paymentKey, orderId: tossOrderId, amount: totalAmount }`로 호출한다(Authorization: Basic `Base64(secretKey + ":")`). **토스 confirm이 성공(status `DONE`)한 경우에만** `PENDING→PAID` 전이, `tossPaymentKey` 저장, 상품 `RESERVED→SOLD_OUT`, `paidAt=now`.
- **토스 confirm 실패 시 미전이**: 토스가 실패 응답(에러코드/4xx 등)을 반환하면 주문은 `PENDING`을 유지하고 상품 예약도 그대로 둔다(만료까지 유효). 토스 에러는 도메인 예외로 매핑해 `400`(결제 실패)으로 반환한다.
- 이미 `PAID`면 **멱등** 처리: 토스를 **재호출하지 않고** 동일 응답을 반환하며 부수효과(중복 전이)를 일으키지 않는다.

### 취소

- `PENDING` 주문 취소: 토스 호출 없이 `CANCELED`로 전이하고 상품 예약을 `ACTIVE`로 해제한다(아직 결제되지 않았으므로 환불 대상 아님).
- `PAID` 주문 취소: `tossPaymentKey`로 토스 cancel(`POST /v1/payments/{paymentKey}/cancel`, `{ cancelReason }`)을 호출하고 **성공한 경우에만** `REFUNDED`로 전이하고 상품을 `SOLD_OUT→ACTIVE`로 복구한다. 토스 cancel 실패 시 전이/상품 복구 없이 도메인 예외로 매핑해 거부한다.
- 이미 종결 상태(`CANCELED`/`REFUNDED`/`EXPIRED`)면 취소 불가(`409`).

## 도메인 경계

`order`는 신규 도메인이며 타 도메인 엔티티에 직접 침투하지 않는다.

- product: 상품 가용성·예약/판매/해제 전이는 **`ProductService`의 예약 API**(reserve/sell/release)를 통해 호출한다. 상품 가격·상태는 product가 제공한다. `Product` 엔티티 직접 조작 금지.
- cart: 활성 카트 항목 읽기/비우기는 **`CartService`의 공개 메서드**를 통해 호출한다(`CartProduct` 직접 접근 금지).
- auth: 배송지는 **`AddressService.get(BUYER, buyerId, addressId)`**(`AddressResponse` 스냅샷 DTO)로 조회한다. `Address` 엔티티 직접 접근 금지.
- 상품 전이 결합도가 문제가 되면 `ApplicationEvent`로 단방향 분리한다(설계 §1 옵션).
- 토스(외부 PG): `order` 도메인 내부의 **`TossPaymentClient`**(Spring `RestClient`)로만 호출한다. 토스 응답/에러는 클라이언트에서 도메인 예외로 매핑해 `OrderService`로 전달하며, 토스 SDK/응답 타입이 다른 도메인으로 새지 않게 한다(도메인 경계 단방향 유지).

## 인수 기준 (Acceptance Criteria)

각 항목은 테스트로 커버한다(프로세스 규칙은 `CLAUDE.md`). 동작/계약 변경 시 이 표를 먼저 갱신하고 테스트를 함께 수정한다. 테스트 메서드/주석에 AC ID(예: `ORDER-AC-01`)를 참조한다.

| ID | 인수 기준 (Given–When–Then) | 커버 테스트 |
| --- | --- | --- |
| ORDER-AC-01 | 존재하지 않거나 비활성 buyer가 주문 생성/조회/취소/결제를 요청하면 `404`를 반환한다 | `OrderServiceTest` |
| ORDER-AC-02 | 활성 카트 항목이 모두 `ACTIVE`일 때 장바구니 주문을 생성하면 항목별 `OrderItem`을 만들고 주문을 `PENDING`으로 저장한다 | `OrderServiceTest` |
| ORDER-AC-03 | 장바구니 주문 생성에 성공하면 현재 활성 카트를 비운다(항목 제거) | `OrderServiceTest` |
| ORDER-AC-04 | 활성 카트가 비어 있는 상태로 장바구니 주문을 요청하면 `400`을 반환한다 | `OrderServiceTest` |
| ORDER-AC-05 | 바로 주문(`productId`)을 생성하면 단일 항목 주문을 `PENDING`으로 만들고 카트는 비우지 않는다 | `OrderServiceTest` |
| ORDER-AC-06 | 주문 항목 중 `ACTIVE`가 아닌(비가용) 상품이 있으면 주문 생성은 `400`을 반환한다 | `OrderServiceTest` |
| ORDER-AC-07 | 주문 생성에 성공하면 각 상품을 `ACTIVE→RESERVED`로 전이하고 `reservationExpiresAt = now + 20분`으로 설정한다 | `OrderServiceTest` |
| ORDER-AC-08 | 동일 상품이 다른 `PENDING`/`PAID` 주문에 이미 잡혀 있으면 주문 생성은 `409 Conflict`를 반환한다 | `OrderServiceTest` |
| ORDER-AC-09 | 주문 생성 시 `totalAmount`는 클라이언트 값이 아니라 항목 상품가 합으로 서버가 계산한다 | `OrderServiceTest` |
| ORDER-AC-10 | 주문 생성 시 선택한 본인 배송지를 주문에 스냅샷(`recipientName`/`phoneNumber`/`zipcode`/`address1`/`address2`) 복사하며, 이후 원본 배송지가 변경/삭제되어도 주문 스냅샷은 보존된다 | `OrderServiceTest` |
| ORDER-AC-11 | 본인 소유가 아니거나 존재하지 않는 `addressId`로 주문을 생성하면 `404`를 반환한다 | `OrderServiceTest` |
| ORDER-AC-12 | 주문 생성 시 각 `OrderItem`에 상품 스냅샷(`productName`/`price`)을 기록하고 `quantity=1`로 저장한다 | `OrderServiceTest` |
| ORDER-AC-13 | 주문 생성 시 고유 `tossOrderId`를 발급한다 | `OrderServiceTest` |
| ORDER-AC-14 | `PENDING` 주문에 요청 `amount`가 `totalAmount`와 일치하는 결제 승인을 하고 토스 confirm이 성공하면 `PENDING→PAID`로 전이하고 상품을 `RESERVED→SOLD_OUT`, `paymentKey` 저장, `paidAt`을 기록한다 | `OrderServiceTest` |
| ORDER-AC-15 | 결제 승인 시 요청 `amount`가 `totalAmount`와 다르면 토스를 호출하지 않고 `400`을 반환하고 상태를 바꾸지 않는다 | `OrderServiceTest` |
| ORDER-AC-16 | 예약이 만료된(`now > reservationExpiresAt`) `PENDING` 주문에 결제 승인을 하면 토스 호출 전에 주문을 `EXPIRED`로 전이하고 `410 Gone`을 반환한다(상품은 `ACTIVE`로 해제) | `OrderServiceTest` |
| ORDER-AC-17 | 이미 `PAID`인 주문에 동일한 결제 승인을 다시 하면 멱등하게 동일 결과를 반환하고 중복 전이/부수효과를 일으키지 않는다 | `OrderServiceTest` |
| ORDER-AC-18 | 주문 목록 조회는 해당 buyer의 주문을 최신순으로, 각 주문의 항목을 포함해 반환한다(N+1 없이) | `OrderServiceTest` |
| ORDER-AC-19 | 주문 상세 조회는 해당 주문과 항목, 배송지 스냅샷, 금액, 상태를 반환한다 | `OrderServiceTest` |
| ORDER-AC-20 | 다른 buyer 소유이거나 존재하지 않는 `orderId`를 조회/취소/결제하면 `404`를 반환한다(소유자 불일치) | `OrderServiceTest` |
| ORDER-AC-21 | `PENDING` 주문을 취소하면 `CANCELED`로 전이하고 상품 예약을 `ACTIVE`로 해제한다 | `OrderServiceTest` |
| ORDER-AC-22 | `PAID` 주문을 취소하면 `REFUNDED`로 전이하고 상품을 `SOLD_OUT→ACTIVE`로 복구한다 | `OrderServiceTest` |
| ORDER-AC-23 | 이미 종결 상태(`CANCELED`/`REFUNDED`/`EXPIRED`)인 주문을 취소하면 `409`를 반환한다 | `OrderServiceTest` |
| ORDER-AC-24 | `PENDING`이며 `now > reservationExpiresAt`인 주문에 접근(목록/상세/취소/결제)하면 lazy로 `EXPIRED` 전이하고 상품 예약을 `ACTIVE`로 해제한다 | `OrderServiceTest` |
| ORDER-AC-25 | `PENDING` 주문 결제 승인 시 토스 confirm(`POST /v1/payments/confirm`, `{paymentKey, orderId=tossOrderId, amount=totalAmount}`)이 성공(status `DONE`)한 경우에만 `PENDING→PAID`로 전이하고 상품을 `RESERVED→SOLD_OUT`으로 만든다 | `OrderServiceTest` |
| ORDER-AC-26 | 토스 confirm이 실패(에러 응답)하면 주문을 `PENDING`으로 유지하고 상품 전이도 하지 않으며(예약은 만료까지 유효) `400`(결제 실패)을 반환한다 | `OrderServiceTest` |
| ORDER-AC-27 | 결제 승인 시 토스 confirm 응답 `amount`가 주문 `totalAmount`와 다르면(요청 `amount`↔`totalAmount`↔토스 응답 `amount` 3자 불일치) `400`으로 거부하고 `PENDING`을 유지한다 | `OrderServiceTest` |
| ORDER-AC-28 | `PAID` 주문 취소 시 `tossPaymentKey`로 토스 cancel(`POST /v1/payments/{paymentKey}/cancel`)을 호출하고 성공한 경우에만 `REFUNDED`로 전이하며 상품을 `SOLD_OUT→ACTIVE`로 복구한다 | `OrderServiceTest` |
| ORDER-AC-29 | `PAID` 주문 취소 시 토스 cancel이 실패하면 상태/상품을 바꾸지 않고 `400`(환불 실패)으로 거부한다 | `OrderServiceTest` |
| ORDER-AC-30 | 이미 `PAID`인 주문에 결제 승인을 다시 하면 토스 confirm을 재호출하지 않고 멱등하게 동일 결과를 반환한다(ORDER-AC-17 멱등 규칙이 토스 무호출까지 포함) | `OrderServiceTest` |

## 비기능 요구사항

- 예약 판단 기준은 상품 상태(`products.status`)와 주문의 `reservation_expires_at`이다.
- 만료 처리는 별도 스케줄러 없이 요청 진입 시점(lazy)에 수행한다(cart와 동일 원칙).
- 예외는 도메인 advice(`OrderRestControllerAdvice`)로 일관 처리하고, 응답은 `_common`/도메인 `ApiResponse` 패턴을 따른다.
- 금액은 `BigDecimal`로 다루며 비교는 `compareTo` 기준(스케일 무관)으로 한다.
