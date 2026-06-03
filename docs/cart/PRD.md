# PRD — cart (장바구니/예약 락)

`cart` 도메인은 구매자(회원) 및 게스트(비회원) 장바구니와 장바구니 상품 추가/삭제, 상품 단위 임시 예약 락을 담당한다.

- 회원 베이스 경로: `/api/buyers/{buyerId}/carts/{cartId}`
- 게스트 베이스 경로: `/api/guest/carts` (`Guest-Token` 헤더로 식별)
- 코드: `com.woobeee.artmarketplace.cart`
- 전역 맥락: [`../_global/PRD.md`](../_global/PRD.md)

## 목표

- 구매자가 상품을 장바구니에 담는 동안, 재고 1개 상품을 다른 구매자가 동시에 담거나 구매하지 못하게 한다.
- 비회원(게스트)도 동일한 20분 예약 락으로 상품을 담을 수 있다.
- 활성 장바구니는 마지막 활동 기준 **20분** 동안 유효하며, 만료되면 담긴 상품 예약을 자동 해제한다.
- 게스트가 BUYER로 로그인/회원가입하면 게스트 장바구니를 회원 장바구니로 자동 병합한다.

## 모델

- `Cart`(상태 `CartStatus`, `expiresAt`, 소유자), `CartProduct`(cartId, buyerId, productId).
- 카트 소유자는 회원(`buyerId`) 또는 게스트(`guestToken`) 중 **하나**다. `Cart.buyerId`·`Cart.guestToken`·`CartProduct.buyerId`는 nullable이며, 게스트 카트는 `buyerId=null`+`guestToken` 보유, 회원 카트는 그 반대다.
- `CartStatus`: `ACTIVE`, `EXPIRED`, `DELETED`. 만료/락 로직은 소유자와 무관하게 동일하게 적용된다.
- 상품 예약은 `product`의 `ProductStatus`(`ACTIVE` ↔ `RESERVED`) 전이로 표현한다.
- 게스트 토큰은 `TokenGenerator`로 발급하는 불투명 토큰이며 응답 `CartResponse.guestToken`으로 반환한다(회원 응답에서는 null).
- 저장소: `CartRepository`, `CartProductRepository` (Spring Data JPA 파생 메서드).
- 상세 모델·병합 결정: [`adr/ADR-002-guestcart.md`](adr/ADR-002-guestcart.md).

## 핵심 기능 (엔드포인트)

| 기능 | 메서드 · 경로 |
| --- | --- |
| 장바구니 조회 (회원) | `GET /api/buyers/{buyerId}/carts/{cartId}` |
| 장바구니 상품 추가 (회원) | `POST /api/buyers/{buyerId}/carts/{cartId}` (body: `productId`) |
| 장바구니 삭제 (회원) | `DELETE /api/buyers/{buyerId}/carts/{cartId}` |
| 장바구니 상품 삭제 (회원) | `DELETE /api/buyers/{buyerId}/carts/{cartId}/products/{productId}` |
| 장바구니 조회 (게스트) | `GET /api/guest/carts` (`Guest-Token`) |
| 장바구니 상품 추가 (게스트) | `POST /api/guest/carts` (`Guest-Token`; 없으면 신규 발급) |
| 장바구니 삭제 (게스트) | `DELETE /api/guest/carts` (`Guest-Token`) |
| 장바구니 상품 삭제 (게스트) | `DELETE /api/guest/carts/products/{productId}` (`Guest-Token`) |

## 동작 규칙 (코드 기준)

- **락 기간**: `CART_LOCK_DURATION = 20분`. 조회/추가 성공 시 활성 장바구니의 `expiresAt`을 `now + 20분`으로 연장한다.
- **새 장바구니**: `cartId == 0`이면 구매자의 최신 활성 장바구니를 재사용하거나, 없으면 새로 생성한다(`resolveCartForAdd`). `DELETED` 장바구니에 추가하면 `410 Gone`.
- **`cartId=0` 조회**: 조회(`getCart`)도 `cartId == 0`이면 구매자의 최신 활성 장바구니를 찾아 반환한다. 다만 **추가와 달리 새 장바구니를 생성하지 않고**, 활성 장바구니가 없으면 빈 장바구니 응답(`products` 없음, `status=ACTIVE`)을 돌려준다. 프론트는 항상 `cartId=0`으로 조회해 구매자의 현재 장바구니를 가져온다.
- **구매자 검증**: 추가 시 구매자가 존재하고 활성이어야 한다. 아니면 `404`.
- **상품 검증**: 상품이 없으면 `404`, 담을 수 없는 상태면 `400`("not available").
- **타 장바구니 락 충돌**: 동일 상품이 다른 활성 장바구니(`status=ACTIVE` & `expiresAt > now`)에 있으면 `409 Conflict`(`assertProductNotLockedByOtherCart`).
- **예약 전이**: 새로 담으면 `product.reserve()`로 `RESERVED` 전환. 이미 담긴 상품이 `ACTIVE`면 다시 `reserve()`.
- **해제**: 장바구니/상품 삭제 시 해당 `cart_product`를 제거하고 상품을 `releaseReservation()`으로 `ACTIVE` 복구. 장바구니 삭제는 `DELETED` 상태로 전이.
- **만료 청소**: 조회/추가 진입 시 `expireOldCarts(now)`가 만료된 활성 장바구니를 `EXPIRED`로 바꾸고 담긴 상품 예약을 해제한다.
- **소유자 추상화**: 서비스 핵심 메서드는 `CartOwner`(`BuyerOwner`|`GuestOwner`) 기준으로 동작한다. 회원 라우트는 `BuyerOwner`, 게스트 라우트는 `GuestOwner`로 매핑한다.
- **게스트 담기**: 첫 담기에서 `Guest-Token`이 없으면 서버가 불투명 토큰을 발급하며 게스트 카트(`buyerId=null`, `guestToken`)를 생성하고 응답에 토큰을 반환한다. 이후 요청은 같은 토큰의 활성 카트를 재사용한다.
- **게스트 만료**: 게스트 카트도 동일한 20분 lazy 만료가 적용되어, 만료 시 담긴 상품 예약을 해제한다.
- **타 장바구니 락 충돌(소유자 무관)**: 충돌 판정은 `cartId` 기준이라 회원/게스트를 가리지 않는다. 동일 상품이 다른 활성 카트에 있으면 `409 Conflict`.
- **회원 전환 시 병합** (`CartMergeService`, auth가 발행하는 `MemberAuthenticatedEvent{buyerId, guestToken}`의 동기 리스너):
  - 게스트 카트가 없거나 비었으면 no-op.
  - 회원 활성 카트가 없으면 게스트 카트를 re-own(`buyerId=member`, `guestToken=null`).
  - 회원 활성 카트가 있으면 게스트 항목을 회원 카트로 이동(중복 상품은 1개 유지, 상품은 계속 `RESERVED`), 게스트 카트는 `EXPIRED`, 회원 카트 락을 `now + 20분`으로 연장.
  - SELLER 로그인/가입은 토큰을 무시하고 병합하지 않는다.

상세 설계: [`adr/ADR-001-usercart.md`](adr/ADR-001-usercart.md), [`adr/ADR-002-guestcart.md`](adr/ADR-002-guestcart.md).

## 인수 기준 (Acceptance Criteria)

각 항목은 테스트로 커버한다(프로세스 규칙은 `CLAUDE.md`). 동작/계약 변경 시 이 표를 먼저 갱신하고 테스트를 함께 수정한다.

| ID | 인수 기준 (Given–When–Then) | 커버 테스트 |
| --- | --- | --- |
| CART-AC-01 | 존재하지 않거나 비활성 구매자가 상품 추가를 요청하면 `404`를 반환한다 | `CartServiceTest` |
| CART-AC-02 | 존재하지 않는 상품을 추가하면 `404`를 반환한다 | `CartServiceTest` |
| CART-AC-03 | 담을 수 없는 상태(비 `ACTIVE`) 상품을 추가하면 `400`을 반환한다 | `CartServiceTest` |
| CART-AC-04 | `cartId=0`이고 활성 장바구니가 없으면 새 장바구니를 생성해 담는다 | `CartServiceTest` |
| CART-AC-05 | `cartId=0`이고 활성 장바구니가 있으면 그 장바구니를 재사용한다 | `CartServiceTest` |
| CART-AC-06 | `DELETED` 장바구니에 추가하면 `410 Gone`을 반환한다 | `CartServiceTest` |
| CART-AC-07 | 동일 상품이 다른 활성 장바구니(`ACTIVE` & `expiresAt > now`)에 있으면 `409 Conflict`를 반환한다 | `CartServiceTest` |
| CART-AC-08 | 추가에 성공하면 상품을 `RESERVED`로 전이하고 `cart_product`를 생성한다 | `CartServiceTest` |
| CART-AC-09 | 조회/추가에 성공하면 활성 장바구니 `expiresAt`을 `now + 20분`으로 연장한다 | `CartServiceTest` |
| CART-AC-10 | 장바구니 삭제 시 상태를 `DELETED`로 바꾸고 담긴 상품을 `ACTIVE`로 복구한다 | `CartServiceTest` |
| CART-AC-11 | 장바구니 상품 삭제 시 해당 `cart_product`를 제거하고 상품을 `ACTIVE`로 복구한다 | `CartServiceTest` |
| CART-AC-12 | 만료된 활성 장바구니에 진입하면 `EXPIRED`로 바꾸고 담긴 상품 예약을 해제한다 | `CartServiceTest` |
| CART-AC-13 | `cartId=0`으로 조회하면 구매자의 최신 활성 장바구니를 반환하고 `expiresAt`을 `now + 20분`으로 연장한다 | `CartServiceTest` |
| CART-AC-14 | `cartId=0`으로 조회 시 활성 장바구니가 없으면 빈 장바구니(`products` 없음)를 반환하고 새 장바구니를 생성하지 않는다 | `CartServiceTest` |
| CART-AC-15 | `Guest-Token` 없이 게스트가 담기를 요청하면 게스트 카트(`buyerId=null`, `guestToken`)를 생성하고 상품을 `RESERVED`로 전이하며 발급된 `guestToken`을 응답으로 반환한다 | `CartServiceTest` |
| CART-AC-16 | 기존 게스트 활성 카트의 `Guest-Token`으로 담기를 요청하면 새 카트를 만들지 않고 그 카트를 재사용한다 | `CartServiceTest` |
| CART-AC-17 | 게스트 활성 카트가 만료(20분 경과)된 뒤 진입하면 카트를 `EXPIRED`로 바꾸고 담긴 상품 예약을 해제한다 | `CartServiceTest` |
| CART-AC-18 | 동일 상품이 다른 활성 카트(회원/게스트 무관)에 들어 있으면 게스트 담기 요청은 `409 Conflict`를 반환한다 | `CartServiceTest` |
| CART-AC-19 | 병합 시 토큰에 해당하는 게스트 활성 카트가 없거나 비어 있으면 아무 변경도 하지 않는다(no-op) | `CartMergeServiceTest` |
| CART-AC-20 | 병합 시 회원 활성 카트가 없으면 게스트 카트를 re-own한다(`buyerId=member`, `guestToken=null`, 항목 `buyerId` 갱신, 상품 상태 유지) | `CartMergeServiceTest` |
| CART-AC-21 | 병합 시 회원 활성 카트가 있으면 게스트 항목을 회원 카트로 이동하되 중복 상품은 1개만 유지하고, 게스트 카트는 `EXPIRED`로, 회원 카트 락은 `now + 20분`으로 연장하며 상품은 `RESERVED`를 유지한다 | `CartMergeServiceTest` |
| CART-AC-22 | SELLER로 로그인/회원가입하면 `guestCartToken`을 무시하고 병합 이벤트를 발행하지 않는다(병합 미수행) | `CartMergeServiceTest` |

## 비기능 요구사항

- 예약 판단 기준은 상품 상태(`products.status=RESERVED`)와 활성 장바구니 만료 시각(`cart.expires_at`)이다.
- 만료 처리는 별도 스케줄러 없이 요청 진입 시점(lazy)에 수행한다.
- 예외는 `CartRestControllerAdvice`로 일관 처리한다.
