# ADR-001. 장바구니 담기는 상품 상태 + 장바구니 만료 시각으로 20분 예약 락을 구현한다

- 상태: **대체됨(superseded)** — C-1(2026-06-12)에서 예약 락이 cart → order로 이전됨. [`../../order/adr/ADR-002-lockmigration.md`](../../order/adr/ADR-002-lockmigration.md) 참조.
- 범위: cart

> **갱신 주석(C-1)**: 아래 결정은 더 이상 유효하지 않다. 담기는 상품을 예약하지 않으며(`product.reserve()` 호출 제거), 카트는 만료되지 않는다(`expiresAt`/`extendLock`/`expireOldCarts`/`assertProductNotLockedByOtherCart` 제거). 상품 예약(20분)은 주문 생성 시점에 `order` 도메인이 수행한다. `cart.expires_at` 컬럼과 `CartStatus.EXPIRED`는 스키마 호환을 위해 물리적으로 남아 있으나 사용하지 않는다. 이전 경위·트레이드오프는 order ADR-002에 정리되어 있다. 이하 원문은 역사적 맥락으로 보존한다.

## 맥락

상품은 재고 1개 단위라, 한 구매자가 장바구니에 담은 동안 다른 구매자가 같은 상품을 담거나 구매하면 안 된다. 동시에 무기한 점유를 막기 위해 일정 시간 뒤 자동으로 풀려야 한다.

## 결정

전용 분산 락 컴포넌트 대신 **도메인 상태 기반 예약**으로 구현한다.

- **예약 표시**: 상품을 담으면 `Product`를 `RESERVED`로 전이(`product.reserve()`). 빼거나 만료되면 `ACTIVE`로 복구(`product.releaseReservation()`).
- **시간 제한**: `Cart.expiresAt`을 두고, 활동(조회/추가)마다 `now + 20분`(`CART_LOCK_DURATION`)으로 연장(`extendLock`).
- **충돌 판정**: 같은 상품이 *다른* 활성 장바구니(`status=ACTIVE` AND `expiresAt > now`)에 들어 있으면 `409 Conflict`. (`assertProductNotLockedByOtherCart`)
- **만료 회수**: 요청 진입 시 `expireOldCarts(now)`로 만료된 활성 장바구니를 `EXPIRED` 처리하고 담긴 상품 예약을 일괄 해제. 별도 스케줄러를 두지 않는다(lazy expiry).
- 모든 변경은 `@Transactional` 서비스 메서드 안에서 일어난다.

## 근거

- 예약 상태가 `Product`/`Cart` 엔티티에 영속되므로 별도 락 스토어 없이 일관성을 유지하고 조회 응답에 바로 반영된다.
- 만료를 lazy로 처리해 스케줄러/배치 인프라 의존을 없앤다.

## 트레이드오프 / 한계

- 만료는 누군가 장바구니 API를 호출할 때 회수된다. 아무도 접근하지 않으면 `RESERVED` 상태가 만료 시각 이후에도 잠시 남을 수 있다(다음 진입 시 해제).
- 동시 추가 경쟁은 트랜잭션과 충돌 검사로 막지만, 강한 동시성 보장이 필요해지면 DB 락/유니크 제약 또는 별도 예약 테이블을 검토한다.

## 향후 과제

- 트래픽 증가 시: 만료 회수를 스케줄러/이벤트로 보완하거나, 상품 단위 비관적 락 도입 검토.
