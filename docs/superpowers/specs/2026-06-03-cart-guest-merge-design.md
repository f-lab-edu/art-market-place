# Spec — 게스트 장바구니 + 로그인/회원가입 시 회원 장바구니 자동 병합

- 날짜: 2026-06-03
- 도메인: cart (주), auth (트리거)
- 상태: 설계 확정, 구현 대기
- 원 설계: `_workspace/00_design.md`

## 1. 목표

1. 비회원(게스트)도 서버 장바구니를 만들어 상품을 담을 수 있다. 회원 장바구니와 동일한 20분 예약 락(상품 `RESERVED` 전이 + lazy 만료)을 적용한다.
2. 게스트가 BUYER로 회원가입하거나 BUYER로 로그인하면, 보유 중인 게스트 장바구니가 회원 장바구니로 자동 병합된다.
3. SELLER 로그인/가입은 병합하지 않는다.

비목표(YAGNI): 수량 컬럼 도입 없음(product는 1점=1개, 예약은 이진), 게스트 토큰 만료/회전 정책 신설 없음(카트 만료로만 다룸), 게스트 주문/결제 없음.

## 2. 데이터 모델 변경

소유자는 회원(`buyerId`) 또는 게스트(`guestToken`) 중 **하나**다.

| 엔티티 | 컬럼 | 변경 | 비고 |
| --- | --- | --- | --- |
| `Cart` | `buyerId` | `nullable=false` → `nullable=true` | 게스트 카트는 null |
| `Cart` | `guestToken` | 신규, `nullable`, 인덱스 | 게스트 카트 소유자 식별. 회원 카트는 null |
| `CartProduct` | `buyerId` | `nullable=false` → `nullable=true` | 게스트 항목은 null |

- `CartStatus`(`ACTIVE`/`EXPIRED`/`DELETED`), `expiresAt`, 20분 락, lazy 만료는 소유자와 무관하게 그대로 동작한다.
- `Product`/`ProductStatus`: 변경 없음.
- `cart_product`의 `uk_cart_product_cart_id_product_id` 유니크 제약은 유지(병합 시 중복 처리에 의존).
- DDL/문서/`SchemaValidationTest`는 schema-doc-keeper가 처리(상세는 구현 계획의 "스키마 변경 항목").

## 3. 소유자 추상화 (`CartOwner`)

```text
sealed interface CartOwner permits BuyerOwner, GuestOwner
record BuyerOwner(Long buyerId)
record GuestOwner(String token)
```

- 핵심 서비스 메서드(`getCart`, `addProduct`, `deleteCart`, `deleteProduct`, `resolveCartForAdd`, 소유자 카트 조회)가 `CartOwner` 기준으로 동작한다.
- 회원 라우트는 컨트롤러에서 `BuyerOwner`로, 게스트 라우트는 `GuestOwner`로 매핑한다.
- 타 카트 락 충돌 판정(`assertProductNotLockedByOtherCart`)은 `cartId` 기준이므로 회원/게스트를 가리지 않고 그대로 동작한다(동일 상품 동시 점유 차단).

## 4. API

### 4.1 기존 회원 라우트 (무변경)

`/api/buyers/{buyerId}/carts/{cartId}` — 조회/추가/삭제/상품삭제. 내부에서 `BuyerOwner(buyerId)`로 매핑.

### 4.2 게스트 라우트 (신규 컨트롤러, 공유 서비스 위임)

| 기능 | 메서드 · 경로 | 식별 |
| --- | --- | --- |
| 담기/카트 생성 | `POST /api/guest/carts` | `Guest-Token` 헤더(없으면 신규 발급) |
| 조회 | `GET /api/guest/carts` | `Guest-Token` |
| 상품 삭제 | `DELETE /api/guest/carts/products/{productId}` | `Guest-Token` |
| 카트 삭제 | `DELETE /api/guest/carts` | `Guest-Token` |

- 첫 담기에서 `Guest-Token`이 없으면 서버가 `TokenGenerator`로 불투명 토큰을 발급하며 카트를 생성한다.
- 응답은 기존 `CartResponse`에 `guestToken` 필드를 추가해 반환한다(회원 응답에서는 null).
- 클라이언트는 이후 요청에 `Guest-Token` 헤더로 토큰을 재전송한다.

### 4.3 auth 요청에 게스트 토큰 실어 보내기

- `BuyerSignupRequest`, `LoginRequest`에 선택 필드 `guestCartToken`(nullable) 추가.
- `signupBuyer`/`login`이 토큰을 `GoogleAuthorizationContext`에 담아 OAuth state(Redis)에 보관.
- 콜백 `completeGoogleAuthorization`에서 세션 발급 직후 같은 트랜잭션에서 병합 이벤트를 발행.

## 5. 병합 흐름

### 5.1 트리거 (auth → cart, 단방향 이벤트)

- `GoogleAuthorizationContext`에 `guestCartToken`(nullable) 추가.
- `signupBuyer(identity, context, ip)` / `login(...)`(BUYER 분기)이 세션 발급 직후 `MemberAuthenticatedEvent{buyerId, guestToken}`를 발행한다.
- SELLER 분기는 발행하지 않는다(토큰 무시).
- 이벤트는 같은 트랜잭션(`completeGoogleAuthorization`의 `@Transactional`) 안에서 동기 리스너가 처리한다.

### 5.2 병합 로직 (`CartMergeService`, cart 도메인, 이벤트 리스너)

토큰으로 게스트 활성 카트(`status=ACTIVE` & 만료 전)를 조회한 뒤:

1. **게스트 카트 없음 / 비어 있음** → no-op.
2. **회원 활성 카트 없음** → 게스트 카트를 그대로 re-own: `buyerId=member`, `guestToken=null`. 게스트 항목의 `buyerId`도 회원으로 갱신. 예약 소유권이 자연 이전된다(상품 상태 변경 없음).
3. **회원 활성 카트 있음** → 게스트 `cart_product`를 회원 카트로 이동.
   - 회원 카트에 이미 있는 상품(중복)은 1개만 유지(게스트 쪽 항목 제거, 상품은 계속 `RESERVED`).
   - 중복 아닌 항목은 `cartId`를 회원 카트로, `buyerId`를 회원으로 갱신.
   - 게스트 카트는 `EXPIRED` 처리(소유 상품을 잃었으므로 예약 해제 대상 아님).
   - 회원 카트 락을 `now + 20분`으로 연장.

병합 전 과정은 상품 상태를 `RESERVED`로 유지한다(예약이 회원으로 인계될 뿐 해제하지 않는다).

## 6. 도메인 경계 영향

- 새 의존은 **auth → cart 단방향**, 그리고 **Spring `ApplicationEvent`로만** 연결한다. auth는 cart 패키지를 import하지 않는다.
- 이벤트: `MemberAuthenticatedEvent{Long buyerId, String guestToken}` — auth가 발행, cart가 리스너 보유.
- 리스너는 동기(`@TransactionalEventListener`(BEFORE_COMMIT) 또는 직접 호출 동기 리스너)로 콜백 트랜잭션 안에서 병합해 원자성을 보장한다.
- cart → auth 기존 의존(`BuyerRepository`로 구매자 검증)은 유지(역방향 없음).

## 7. 테스트 전략

- AC는 `docs/cart/PRD.md`의 인수 기준 표가 단일 출처. 신규 게스트/병합 AC는 **CART-AC-15부터** 부여(13·14는 기존 `cartId=0` 조회에 이미 사용 중).
- 커버 테스트:
  - 게스트 단건 동작(담기/재사용/만료/타카트 충돌) → `CartServiceTest`.
  - 병합 분기(no-op/re-own/이동·중복·종료·락연장/셀러 무시) → 신규 `CartMergeServiceTest`.
  - 이벤트 발행 검증(BUYER 발행 / SELLER 미발행)은 auth 단의 테스트 또는 `CartMergeServiceTest`의 리스너 단위 테스트로 커버.
- `SchemaValidationTest`가 nullable `buyer_id` + 신규 `guest_token`(+인덱스)을 포함해 통과해야 한다.

## 8. 문서 갱신 목록

- `docs/cart/PRD.md` — 모델·엔드포인트·동작 규칙·AC 표(본 spec과 함께 갱신).
- `docs/cart/adr/ADR-002-guestcart.md` — 게스트 소유 + 병합 결정(schema-doc-keeper).
- `docs/ARCHITECTURE.md` — cart↔auth 이벤트 흐름(schema-doc-keeper).
- `docs/_ddl.sql` — cart/cart_product nullable + guest_token 스냅샷(schema-doc-keeper).

## 9. 검증 명령

```bash
./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate
cd front && npm run build
```
