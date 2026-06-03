# 04 — schema-doc-keeper 변경 기록 (게스트 장바구니 + 회원 전환 병합)

출처: 구현된 엔티티 매핑(`Cart.java`, `CartProduct.java`)을 1순위 출처로 삼음. 계획(01)과 구현(02) 차이 없음.

## 갱신 파일

### `docs/_ddl.sql`
- `cart.buyer_id`: `BIGINT NOT NULL` → `BIGINT`(nullable). 엔티티 `@Column(name = "buyer_id")` (NOT NULL 제거)와 일치.
- `cart.guest_token VARCHAR(100)` 추가(nullable). 엔티티 `@Column(name = "guest_token", length = 100)`와 일치(UUID 36자, 여유 100).
- `cart_product.buyer_id`: `BIGINT NOT NULL` → `BIGINT`(nullable).
- 인덱스 `idx_cart_guest_token ON cart (guest_token)` 추가. 엔티티 `@Table(indexes = @Index(name = "idx_cart_guest_token", columnList = "guest_token"))`와 일치.
- 유니크 `uk_cart_product_cart_id_product_id` 유지. DROP/destructive 문 없음(스냅샷 갱신만).

### `docs/cart/adr/ADR-002-guestcart.md` (신규)
- 형식: 상태/범위/맥락/결정/근거/트레이드오프·한계/향후 과제 (기존 ADR-001 형식 준수).
- 결정: 게스트 소유 모델(buyerId nullable + guestToken, Guest-Token 헤더), CartOwner 추상화(sealed `BuyerOwner`|`GuestOwner`), auth→cart 단방향 이벤트(`MemberAuthenticatedEvent` cart 소유, 동기 `@TransactionalEventListener` 같은 트랜잭션 병합), 병합 3분기(no-op / re-own / union·중복1개·게스트 EXPIRED·락연장), 수량 컬럼 없음(1점=1개).

### `docs/ARCHITECTURE.md`
- cart 모듈 설명: GuestCartController, CartMergeService, CartOwner, MemberAuthenticatedEvent, nullable+guestToken 엔티티 반영.
- 신규 흐름 2개 추가: "게스트 장바구니 흐름", "회원 전환 시 카트 병합 흐름 (cart ↔ auth 이벤트)" — 도메인 경계가 이벤트로 auth→cart 단방향 유지됨 명시.

## PRD 점검 결과 (수정 없음)
`docs/cart/PRD.md`는 spec-author가 이미 갱신했고 구현과 일치 — 보정 불필요.
- 게스트 엔드포인트 4개(GET/POST/DELETE `/api/guest/carts`, DELETE `/api/guest/carts/products/{productId}`) 모두 표에 존재.
- `CartResponse.guestToken`(회원 null) 모델 섹션에 기재.
- CartOwner, MemberAuthenticatedEvent, 병합 3분기 규칙, SELLER 미병합 모두 일치. AC CART-AC-15~22 존재.

## 발견한 매핑/문서 불일치
- 없음. 계획·구현·문서가 정합. 엔티티 매핑(nullable, length 100, 인덱스명, 유니크 유지)이 DDL/ADR/ARCHITECTURE와 1:1로 일치.
- 참고: `idx_cart_guest_token`은 인덱스이며 유니크 제약 아님(만료/삭제 카트가 같은 토큰 재사용 가능, 최신 활성 1건 조회 전제). ADR 한계 절에 명시.

## 검증 권고
- schema 반영 완료. qa-verifier가 `./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate ...`로 `SchemaValidationTest` 통과 확인 필요.
