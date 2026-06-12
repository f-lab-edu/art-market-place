# PRD — cart (장바구니 보관소)

`cart` 도메인은 구매자(회원) 및 게스트(비회원) 장바구니와 장바구니 상품 추가/삭제를 담당한다. **담기는 상품을 예약하지 않으며, 카트는 만료 없는 보관소다.** 상품 예약 락(20분)은 주문 시점에 `order` 도메인이 담당한다([`../order/PRD.md`](../order/PRD.md), [`../order/adr/ADR-002-lockmigration.md`](../order/adr/ADR-002-lockmigration.md)).

- 회원 베이스 경로: `/api/buyers/{buyerId}/carts/{cartId}`
- 게스트 베이스 경로: `/api/guest/carts` (`Guest-Token` 헤더로 식별)
- 코드: `com.woobeee.artmarketplace.cart`
- 전역 맥락: [`../_global/PRD.md`](../_global/PRD.md)

## 목표

- 구매자가 상품을 장바구니에 담아 두고 나중에 주문할 수 있게 한다(순수 보관). 담기는 상품 상태를 바꾸지 않는다.
- 비회원(게스트)도 동일하게 상품을 담을 수 있다.
- 활성 장바구니는 만료 없이 유지되는 보관소다. 상품 가용성은 오직 `ProductStatus`로 판단하며, 동시 점유 차단은 주문 시점에 일어난다.
- 게스트가 BUYER로 로그인/회원가입하면 게스트 장바구니를 회원 장바구니로 자동 병합한다.

## 모델

- `Cart`(상태 `CartStatus`, 소유자), `CartProduct`(cartId, buyerId, productId).
- 카트 소유자는 회원(`buyerId`) 또는 게스트(`guestToken`) 중 **하나**다. `Cart.buyerId`·`Cart.guestToken`·`CartProduct.buyerId`는 nullable이며, 게스트 카트는 `buyerId=null`+`guestToken` 보유, 회원 카트는 그 반대다.
- `CartStatus`: `ACTIVE`, `DELETED`. (`EXPIRED`와 `expiresAt` 컬럼은 스키마 호환을 위해 물리적으로 남아 있으나 **더 이상 사용하지 않는다** — 카트는 만료되지 않는다. 락 이전 경위는 [`../order/adr/ADR-002-lockmigration.md`](../order/adr/ADR-002-lockmigration.md).)
- 담기는 상품 상태를 전이시키지 않는다. 상품 예약(`ACTIVE↔RESERVED`)은 주문 도메인이 수행한다.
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

- **담기는 순수 보관**: 추가는 `cart_product` 행을 생성할 뿐 상품 상태를 바꾸지 않는다(예약하지 않음). 가용성 검증과 동시 점유 차단은 주문 시점(`order` 도메인, `ORDER-AC-06`/`ORDER-AC-08`)으로 이전되었다.
- **카트는 만료 없는 보관소**: 활성 카트는 `status=ACTIVE`만으로 결정한다. 20분 만료/`expiresAt` 연장/`EXPIRED` 전이/만료 청소(`expireOldCarts`)는 제거되었다.
- **새 장바구니**: `cartId == 0`이면 구매자의 최신 활성(`ACTIVE`) 장바구니를 재사용하거나, 없으면 새로 생성한다(`resolveCartForAdd`). `DELETED` 장바구니에 추가하면 `410 Gone`.
- **`cartId=0` 조회**: 조회(`getCart`)도 `cartId == 0`이면 구매자의 최신 활성 장바구니를 찾아 반환한다. 다만 **추가와 달리 새 장바구니를 생성하지 않고**, 활성 장바구니가 없으면 빈 장바구니 응답(`products` 없음, `status=ACTIVE`)을 돌려준다. 프론트는 항상 `cartId=0`으로 조회해 구매자의 현재 장바구니를 가져온다.
- **구매자 검증**: 추가 시 구매자가 존재하고 활성이어야 한다. 아니면 `404`.
- **삭제**: 장바구니 삭제 시 상태를 `DELETED`로 바꾸고 담긴 항목을 제거한다(상품 상태는 그대로). 장바구니 상품 삭제 시 해당 `cart_product`만 제거한다(상품 상태는 그대로).
- **소유자 추상화**: 서비스 핵심 메서드는 `CartOwner`(`BuyerOwner`|`GuestOwner`) 기준으로 동작한다. 회원 라우트는 `BuyerOwner`, 게스트 라우트는 `GuestOwner`로 매핑한다.
- **게스트 담기**: 첫 담기에서 `Guest-Token`이 없으면 서버가 불투명 토큰을 발급하며 게스트 카트(`buyerId=null`, `guestToken`)를 생성하고 응답에 토큰을 반환한다(상품 상태 불변). 이후 요청은 같은 토큰의 활성 카트를 재사용한다.
- **회원 전환 시 병합** (`CartMergeService`, auth가 발행하는 `MemberAuthenticatedEvent{buyerId, guestToken}`의 동기 리스너):
  - 게스트 카트가 없거나 비었으면 no-op.
  - 회원 활성 카트가 없으면 게스트 카트를 re-own(`buyerId=member`, `guestToken=null`).
  - 회원 활성 카트가 있으면 게스트 항목을 회원 카트로 이동하되 중복 상품은 1개만 유지하고 게스트 카트는 `DELETED`로 종결한다(상품 상태/락 변경 없음).
  - SELLER 로그인/가입은 토큰을 무시하고 병합하지 않는다.

상세 설계: [`adr/ADR-001-usercart.md`](adr/ADR-001-usercart.md), [`adr/ADR-002-guestcart.md`](adr/ADR-002-guestcart.md).

## 인수 기준 (Acceptance Criteria)

각 항목은 테스트로 커버한다(프로세스 규칙은 `CLAUDE.md`). 동작/계약 변경 시 이 표를 먼저 갱신하고 테스트를 함께 수정한다.

> **락 마이그레이션(C-1) 반영**: 담기는 더 이상 상품을 예약하지 않고 카트는 만료되지 않는다. 예약·락·만료 관련 AC(`CART-AC-03/07/09/12/17/18`)는 삭제되었고(가용성·동시 점유 차단은 주문 시점 `ORDER-AC-06`/`ORDER-AC-08`로 이전), `CART-AC-08/10/11/13/15/21`은 "상품 상태 불변·만료 없음"으로 수정되었다. ID는 테스트 추적성을 위해 재번호하지 않는다.

| ID | 인수 기준 (Given–When–Then) | 커버 테스트 |
| --- | --- | --- |
| CART-AC-01 | 존재하지 않거나 비활성 구매자가 상품 추가를 요청하면 `404`를 반환한다 | `CartServiceTest` |
| CART-AC-02 | 존재하지 않는 상품을 추가하면 `404`를 반환한다 | `CartServiceTest` |
| CART-AC-04 | `cartId=0`이고 활성 장바구니가 없으면 새 장바구니를 생성해 담는다 | `CartServiceTest` |
| CART-AC-05 | `cartId=0`이고 활성 장바구니가 있으면 그 장바구니를 재사용한다 | `CartServiceTest` |
| CART-AC-06 | `DELETED` 장바구니에 추가하면 `410 Gone`을 반환한다 | `CartServiceTest` |
| CART-AC-08 | 추가에 성공하면 `cart_product`를 생성한다(상품 상태는 바꾸지 않는다 — 담기는 예약하지 않음) | `CartServiceTest` |
| CART-AC-10 | 장바구니 삭제 시 상태를 `DELETED`로 바꾸고 담긴 항목을 제거한다(상품 상태는 그대로) | `CartServiceTest` |
| CART-AC-11 | 장바구니 상품 삭제 시 해당 `cart_product`를 제거한다(상품 상태는 그대로) | `CartServiceTest` |
| CART-AC-13 | `cartId=0`으로 조회하면 구매자의 최신 활성(`ACTIVE`) 장바구니를 반환한다(만료/락 연장 없음) | `CartServiceTest` |
| CART-AC-14 | `cartId=0`으로 조회 시 활성 장바구니가 없으면 빈 장바구니(`products` 없음)를 반환하고 새 장바구니를 생성하지 않는다 | `CartServiceTest` |
| CART-AC-15 | `Guest-Token` 없이 게스트가 담기를 요청하면 게스트 카트(`buyerId=null`, `guestToken`)를 생성하고 `cart_product`를 추가하며 발급된 `guestToken`을 응답으로 반환한다(상품 상태 불변) | `CartServiceTest` |
| CART-AC-16 | 기존 게스트 활성 카트의 `Guest-Token`으로 담기를 요청하면 새 카트를 만들지 않고 그 카트를 재사용한다 | `CartServiceTest` |
| CART-AC-19 | 병합 시 토큰에 해당하는 게스트 활성 카트가 없거나 비어 있으면 아무 변경도 하지 않는다(no-op) | `CartMergeServiceTest` |
| CART-AC-20 | 병합 시 회원 활성 카트가 없으면 게스트 카트를 re-own한다(`buyerId=member`, `guestToken=null`, 항목 `buyerId` 갱신, 상품 상태 유지) | `CartMergeServiceTest` |
| CART-AC-21 | 병합 시 회원 활성 카트가 있으면 게스트 항목을 회원 카트로 이동하되 중복 상품은 1개만 유지하고 게스트 카트는 `DELETED`로 종결한다(상품 상태/락 변경 없음) | `CartMergeServiceTest` |
| CART-AC-22 | SELLER로 로그인/회원가입하면 `guestCartToken`을 무시하고 병합 이벤트를 발행하지 않는다(병합 미수행) | `CartMergeServiceTest` |

> 삭제됨: `CART-AC-03`(담기 가용성 검증 — 주문 시점으로 이전), `CART-AC-07`/`CART-AC-18`(타 카트 락 충돌 — 주문 시점으로 이전), `CART-AC-09`(`expiresAt` 연장), `CART-AC-12`/`CART-AC-17`(카트 만료 — 카트는 만료되지 않음).

## 비기능 요구사항

- 상품 가용성 판단 기준은 상품 상태(`products.status`)뿐이다. 카트는 만료 시각을 사용하지 않는다(예약은 주문 도메인의 `orders.reservation_expires_at`이 담당).
- 카트는 별도 만료/청소 처리를 하지 않는다(만료 없는 보관소).
- 예외는 `CartRestControllerAdvice`로 일관 처리한다.
