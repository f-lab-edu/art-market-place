# ADR-002. 상품 가용성은 ProductStatus 상태 머신으로 관리하고, 예약은 cart와 공유한다

- 상태: 적용
- 범위: product (cart와 공유)

## 맥락

상품은 재고 1개 단위다. 이미지 업로드 비동기 처리, 장바구니 예약, 품절 등 여러 생명주기 상태를 한 곳에서 일관되게 다뤄야 하고, 장바구니 도메인이 같은 상태를 신뢰할 수 있어야 한다.

## 결정

`ProductStatus` enum으로 상태 머신을 정의하고, 전이는 `Product` 엔티티 메서드로만 수행한다.

- 상태: `IMAGE_PENDING`, `ACTIVE`, `RESERVED`, `SOLD_OUT`, `IMAGE_FAILED`.
- 엔티티에는 상태와 별도로 `active`(논리적 활성/노출 여부) boolean 플래그가 함께 있다.
- 전이 메서드(불변식 포함):
  - `create()` → `IMAGE_PENDING`으로 시작.
  - `activate()` → `ACTIVE` (이미지 이동 성공 후 호출).
  - `markImageFailed()` → `IMAGE_FAILED`, `markImagePending()` → `IMAGE_PENDING`.
  - `reserve()` → `RESERVED`. **단, `active && status == ACTIVE`일 때만 허용**하며 아니면 `IllegalStateException`.
  - `releaseReservation()` → `active && status == RESERVED`일 때만 `ACTIVE`로 복구.
  - `isAvailableForCart()` → `active && status == ACTIVE`.
- 이미지 업로드 흐름과의 관계: 등록 직후 `IMAGE_PENDING` → 커밋 후 이동 성공 시 `activate()`, 실패 시 `markImageFailed()`([`ADR-001-imageupload.md`](ADR-001-imageupload.md)).

## cart와의 공유

- 장바구니 담기/해제는 `CartService`가 `Product.reserve()` / `releaseReservation()`을 직접 호출해 상태를 전이한다.
- 예약 판단의 단일 기준은 `products.status`(+ 활성 장바구니 `expires_at`)다. cart는 별도 락 컬럼을 두지 않는다([`../../cart/adr/ADR-001-usercart.md`](../../cart/adr/ADR-001-usercart.md)).
- 즉 product가 상태 머신의 소유자이고, cart는 정의된 전이 메서드를 통해서만 상태를 바꾼다.

## 근거

- 전이 규칙을 엔티티에 가둬, 잘못된 상태 전이(예: 비활성/예약 상품 재예약)를 불변식으로 막는다.
- cart가 product 내부 필드를 직접 건드리지 않고 의미 있는 메서드만 호출하므로 도메인 경계가 유지된다.

## 트레이드오프 / 한계

- `active` 플래그와 `status`가 함께 있어, 가용성 판단은 항상 둘을 같이 본다(`isAvailableForCart`). 의미 중복으로 보일 수 있어 규칙을 문서로 고정한다.
- 동시 예약 경쟁은 트랜잭션 + 충돌 검사로 막지만, 강한 동시성 보장이 필요하면 DB 제약/락을 검토한다.
