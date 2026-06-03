# 확정 설계 — cart 비회원 장바구니 + 로그인/회원가입 시 회원 장바구니 자동 병합

## 목표
- 비회원(게스트)도 서버에 장바구니를 만들어 상품을 담을 수 있다. 동일한 20분 예약 락 적용.
- 게스트가 회원가입(BUYER) 또는 로그인(BUYER)하면, 게스트 장바구니가 회원 장바구니로 자동 병합된다.

## 확정 결정사항
1. **저장 방식:** 서버 저장 + 게스트 토큰(불투명 토큰). 클라이언트가 토큰 보관·재전송.
2. **병합 정책:** 회원에게 기존 활성 장바구니가 있으면 게스트 항목을 회원 장바구니로 **합집합(union)** 병합. 같은 상품이 양쪽에 있으면 **1개로 유지**(수량 컬럼 없음 — product는 1점=1개 모델, RESERVED는 이진 예약).
3. **병합 트리거:** 접근 A — signup/login 요청에 `guestCartToken`을 실어 OAuth state(`GoogleAuthorizationContext`, Redis)에 보관 → 콜백 `completeGoogleAuthorization`에서 세션 발급 직후 같은 트랜잭션에서 병합.
4. **도메인 경계:** auth가 cart를 직접 import하지 않도록 **Spring ApplicationEvent**(`MemberAuthenticatedEvent{buyerId, guestToken}`)를 auth가 발행, cart의 동기 리스너가 같은 트랜잭션에서 병합 수행.

## 데이터 모델 변경 (스키마 변경 = 문서·SchemaValidationTest 동반)
- `Cart.buyerId` → **nullable**. `Cart`에 `guestToken`(nullable, 인덱스) 추가. 카트는 buyerId 또는 guestToken 중 하나만 소유자.
- `CartProduct.buyerId` → **nullable**.
- `Product`/`ProductStatus`: 변경 없음.
- `docs/_ddl.sql` 스냅샷 갱신.

## 게스트 식별 & 토큰
- 게스트 토큰 = TokenGenerator로 발급하는 불투명 토큰. 첫 담기 시 서버가 카트 생성하며 발급.
- 응답 `CartResponse.guestToken`으로 반환. 클라이언트는 이후 요청에 `Guest-Token` 헤더로 전송.
- 게스트 카트도 동일한 20분 lazy 만료(만료 로직은 소유자 무관이라 그대로 동작).

## CartService 소유자 추상화
- `CartOwner` 도입 (sealed interface 또는 record: `BuyerOwner(Long buyerId)` | `GuestOwner(String token)`).
- 핵심 메서드(resolveCartForAdd, getOwnerCart, addProduct, deleteCart, deleteProduct)가 CartOwner 기준 동작.
- 타 카트 락 충돌 판정은 cartId 기준이라 그대로 동작(회원/게스트 간에도 동일 상품 동시 점유 차단).
- 기존 회원 라우트 `/api/buyers/{buyerId}/carts/{cartId}` 무변경, 내부에서 BuyerOwner로 매핑.

## 게스트 API (신규 컨트롤러, 공유 서비스 위임)
| 기능 | 메서드·경로 | 식별 |
|---|---|---|
| 담기/카트생성 | POST /api/guest/carts | Guest-Token 헤더(없으면 신규 발급, 응답에 토큰 포함) |
| 조회 | GET /api/guest/carts | Guest-Token |
| 상품 삭제 | DELETE /api/guest/carts/products/{productId} | Guest-Token |
| 카트 삭제 | DELETE /api/guest/carts | Guest-Token |

## 병합 로직 (CartMergeService, cart 도메인 / 이벤트 리스너)
1. 토큰으로 게스트 활성 카트 로드 → 없거나 비었으면 no-op.
2. 회원 활성 카트 없으면: 게스트 카트를 그대로 re-own(buyerId=member, guestToken=null) — 예약 소유권 자연 이전.
3. 회원 활성 카트 있으면: 게스트 cart_product들을 회원 카트로 이동, 중복 상품은 1개 유지(상품 계속 RESERVED), 게스트 카트는 EXPIRED 처리. 회원 카트 락 now+20분 연장.
4. SELLER 로그인/가입은 guestCartToken 무시.

## 테스트 (AC 기반 — PRD 표 먼저 갱신, CART-AC-13부터)
- 게스트 담기→카트 생성+예약+토큰 발급 / 토큰으로 기존 게스트 카트 재사용 / 게스트 카트 20분 만료 시 예약 해제 / 게스트·회원 간 타카트 락 충돌(409).
- 병합: 게스트 카트 없음→no-op / 회원 카트 없음→re-own / 회원 카트 있음→이동·중복1개·게스트카트 종료·락 연장 / 셀러 무시.
- CartServiceTest, 신규 CartMergeServiceTest, 이벤트 발행 검증.
- SchemaValidationTest 통과(nullable + guest_token).

## 문서 갱신
- docs/cart/PRD.md(모델·엔드포인트·동작 규칙·AC), 신규 docs/cart/adr/ADR-002-guestcart.md(게스트 소유 + 병합 결정), docs/ARCHITECTURE.md(cart↔auth 이벤트 흐름), docs/_ddl.sql.

## 검증 명령
- `./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate`
- `cd front && npm run build`
