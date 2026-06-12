# ADR-002. 상품 예약 락을 cart에서 order로 이전한다 (담기는 예약하지 않음)

- 상태: 적용
- 범위: order (cart 동작 변경 동반)

## 맥락

기존 모델(cart [`ADR-001-usercart`](../../cart/adr/ADR-001-usercart.md))은 **장바구니 담기 시점**에 상품을 `RESERVED`로 전이하고, 활성 장바구니 `expiresAt`(20분)으로 예약을 유지했다. 이 결합에는 문제가 있었다.

- 담기만 해도 재고 1점 상품이 다른 구매자에게 차단되어, 실제 구매 의사 없이 장바구니에 담아 두는 행위가 판매를 막는다.
- 예약이 cart 만료(`expiresAt`)에 묶여 있어, 카트가 단순 보관소가 되지 못하고 만료/락 청소 로직을 항상 동반했다.
- 동일 상품의 점유 주체가 "어떤 카트"인지에 결합되어, 주문 도메인이 들어오면서 예약의 진짜 주인(주문)과 어긋났다.

주문 도메인(C-1)이 도입되면서 "예약은 구매 의사가 확정되는 주문 시점에 일어나야 한다"는 결정이 확정되었다.

## 결정

상품 예약 락을 **cart → order로 이전**한다.

- **담기는 순수 보관**: `CartService.addProduct`/`addGuestProduct`에서 `product.reserve()`·가용성 검증·타 카트 락 충돌 검사를 제거한다. 담기는 `cart_product` 행 생성만 한다(상품 상태 불변).
- **카트는 만료 없는 보관소**: cart의 20분 만료/`expiresAt` 기반 예약 해제/`EXPIRED` lazy 만료 로직을 제거한다. 활성 카트는 `status=ACTIVE`만으로 결정한다. `expires_at` 컬럼·`CartStatus.EXPIRED` enum은 스키마 호환을 위해 **물리적으로 유지하되 만료 판단에 사용하지 않는다**(생성 시 먼 미래값 `9999-12-31`로 NOT NULL 충족). 물리 제거는 마이그레이션 리스크가 커 본 단계에서는 보류한다.
- **예약은 주문 시점**: 주문 생성 시 각 상품을 `ACTIVE→RESERVED`로 전이하고, 예약 만료 기준은 `orders.reservation_expires_at`(now + 20분)으로 둔다. 동시 점유 차단은 주문 점유 검사(`order_items ⋈ orders WHERE status IN (PENDING, PAID)`)로 한다.
- **상품 가용성 차단도 주문 시점으로 이동**: 비가용 상품 담기 차단(과거 `CART-AC-03`)·타 카트 락 충돌(과거 `CART-AC-07`)은 주문 생성 검증(`ORDER-AC-06`/`ORDER-AC-08`)으로 옮긴다.

## 영향 (동작 변경)

- cart: `expireOldCarts`/`releaseProductReservations`/`assertProductNotLockedByOtherCart`/`lockUntil`/`CART_LOCK_DURATION`/`isActiveAt` 만료·락 경로를 모두 제거. `CartService`가 `ProductRepository`에 더 이상 의존하지 않는다(cart→product 결합 1건 소멸).
- cart 병합(`CartMergeService`): "상품 RESERVED 유지/락 연장" 의미가 사라져 단순 항목 이동(중복 1개 유지)만 남는다. 게스트 카트 종결은 `EXPIRED`(미사용 enum) 대신 `DELETED`로 표기.
- cart PRD AC 갱신: 예약·락·만료 관련 AC(`CART-AC-03/07/09/12/17/18`) 삭제, `CART-AC-08/10/11/13/15/21` 등은 "담기는 예약하지 않음"으로 수정.
- product: 예약 전이는 그대로 product가 소유하되, 호출자가 cart에서 order로 바뀐다.

## 근거

- 예약을 구매 의사 확정 시점(주문)에 묶어, 단순 담기가 판매를 막는 문제를 없앤다.
- 카트를 만료 없는 보관소로 단순화해 락/만료 청소 로직과 cart→product 결합을 제거한다.
- 컬럼/enum을 물리 유지(미사용)함으로써 스키마 무변경으로 마이그레이션 리스크를 최소화한다.

## 트레이드오프 / 한계

- `cart.expires_at`/`CartStatus.EXPIRED`가 사용되지 않는 채로 남아 의미 혼동의 여지가 있다. 문서로 "미사용·order로 이전됨"을 고정하고, 정리 필요 시 별도 스키마 제거 ADR로 다룬다.
- 담기 시 가용성 검증이 없어, 비가용 상품도 카트에 들어갈 수 있다(주문 시점에 `400`으로 차단). 프론트는 상품 상태 배지로 사전 안내한다.

## 향후 과제

- 미사용 `cart.expires_at`/`CartStatus.EXPIRED` 물리 제거(스키마 변경) — 리더 승인 후 별도 진행.
- 주문 점유 검사의 동시성 강화(필요 시 DB 유니크/락) 검토.
