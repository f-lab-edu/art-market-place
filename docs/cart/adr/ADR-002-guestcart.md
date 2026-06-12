# ADR-002. 게스트 장바구니 소유 모델과 회원 전환 시 자동 병합

- 상태: 적용 (단, C-1에서 예약 락 부분은 무효 — 아래 갱신 주석 참조)
- 범위: cart (auth → cart 단방향 이벤트 의존)

> **갱신 주석(C-1, 2026-06-12)**: 예약 락이 cart → order로 이전되어([`../../order/adr/ADR-002-lockmigration.md`](../../order/adr/ADR-002-lockmigration.md)), 본 ADR 본문의 "20분 예약 락", "상품 `RESERVED` 유지", "회원 카트 락 `extendLock(now+20분)` 연장", 게스트 카트 `expire()`(`EXPIRED`) 종결 언급은 더 이상 유효하지 않다. 소유 모델(`buyerId` nullable + `guestToken`)·`CartOwner` 추상화·병합을 auth → cart 단방향 이벤트로 연결한다는 결정은 그대로 유효하다. 현행 병합(union) 분기는 **중복 상품 1개 유지 + 게스트 카트 `DELETED` 종결(상품 상태·락 변경 없음)**로 동작한다.

## 맥락

비회원(게스트)도 회원과 동일하게 상품을 장바구니에 담을 수 있어야 한다(C-1 이전에는 20분 예약 락도 공유했으나 락은 주문 도메인으로 이전됨). 기존 모델은 카트 소유자를 `buyer_id`(NOT NULL)로만 표현해 게스트를 담을 수 없었다. 또한 게스트가 BUYER로 로그인/회원가입하면 담아 둔 상품이 사라지지 않고 회원 카트로 자연스럽게 이어져야 한다.

요구사항은 두 가지다.
- 회원·게스트가 락/만료 로직을 동일하게 공유한다.
- 회원 전환 시 게스트 카트를 회원 카트로 원자적으로 병합한다.

## 결정

### 소유 모델 — buyerId nullable + guestToken

카트 소유자를 회원(`buyerId`) 또는 게스트(`guestToken`) 중 **하나**로 표현한다.

- `Cart.buyerId`를 nullable로 바꾸고(`@Column(name = "buyer_id")`, NOT NULL 제거), `Cart.guestToken`(`@Column(name = "guest_token", length = 100)`, nullable)을 추가한다. 게스트 카트는 `buyerId=null` + `guestToken` 보유, 회원 카트는 그 반대다.
- `CartProduct.buyerId`도 nullable로 바꾼다(게스트 항목은 `buyerId=null`).
- 게스트 토큰은 `TokenGenerator`(UUID 문자열, 36자)로 발급하는 불투명 토큰이며 `Guest-Token` 헤더로 식별한다. 컬럼 길이는 여유를 둔 `VARCHAR(100)`.
- 조회 성능을 위해 `idx_cart_guest_token (guest_token)` 인덱스를 둔다(엔티티 `@Table(indexes = ...)` 선언).
- `cart_product`의 유니크 제약 `uk_cart_product_cart_id_product_id (cart_id, product_id)`는 유지한다(병합 시 중복 방지 전제).
- 수량 컬럼은 두지 않는다. 상품은 재고 1점 = 1개 단위이므로 같은 상품은 카트당 1행만 존재한다.

### CartOwner 추상화

서비스 핵심 로직은 소유자 타입을 추상화한 `CartOwner`(`sealed interface`, `permits BuyerOwner, GuestOwner`) 기준으로 동작한다.

- `BuyerOwner(Long buyerId)` / `GuestOwner(String token)` 두 record로 구현한다.
- 회원 라우트(`/api/buyers/{buyerId}/carts/{cartId}`)는 `BuyerOwner`, 게스트 라우트(`/api/guest/carts`)는 `GuestOwner`로 매핑해 같은 락/만료/충돌 로직을 공유한다.
- 락 충돌 판정(`assertProductNotLockedByOtherCart`)은 `cartId` 기준이라 회원/게스트를 가리지 않는다.
- 게스트는 cartId 라우트가 없어 항상 `NEW_CART_ID(0)`로 진입하고, 토큰 기준 최신 활성 카트를 재사용하거나 없으면 새로 생성한다(`createForGuest`).

### 병합 — auth → cart 단방향 이벤트

회원 전환 시 병합은 도메인 경계를 단방향으로 유지하기 위해 **Spring `ApplicationEvent`로만** 연결한다.

- 이벤트 타입 `record MemberAuthenticatedEvent(Long buyerId, String guestToken)`은 **cart 패키지**(`cart.event`)에 둔다. payload가 cart 병합 전용이므로 cart가 소유하고, auth는 이 타입과 `ApplicationEventPublisher`만 의존한다(cart의 service/repository/entity는 import하지 않는다).
- 발행: `auth.AuthService`가 **BUYER 가입/로그인** 성공 + 토큰 non-blank일 때만 세션 발급 직후 발행한다. SELLER 분기는 미발행. signup/login에서 받은 `guestCartToken`은 `GoogleAuthorizationContext`에 적재되어 OAuth 콜백까지 라운드트립한다(Redis state store에 직렬화).
- 수신: `cart.CartMergeService#onMemberAuthenticated`가 **동기** 리스너(`@EventListener @Transactional`)로 발행 트랜잭션 안에서 실행해, 세션 발급과 병합의 원자성을 보장한다.
- cart → auth 기존 의존(`BuyerRepository`)은 유지한다(역방향 신설 없음).

### 병합 규칙 (3분기)

`CartMergeService`는 토큰의 게스트 활성 카트와 회원 활성 카트 상태에 따라 분기한다.

- **(a) no-op**: 토큰에 해당하는 게스트 활성 카트가 없거나 항목이 없으면 아무 변경도 하지 않는다.
- **(b) re-own**: 회원 활성 카트가 없으면 게스트 카트를 그대로 재소유한다 — `assignToBuyer(buyerId)`(`buyerId` 세팅 + `guestToken=null`), 항목은 `assignToBuyerAndCart`로 `buyerId` 갱신. 상품 상태(`RESERVED`)는 유지.
- **(c) union**: 회원 활성 카트가 있으면 게스트 항목을 회원 카트로 이동한다. 중복 `productId`는 게스트 행을 delete해 1개만 유지하고(상품 상태는 변경하지 않음), 게스트 카트는 `delete()`로 `DELETED` 종결한다. (C-1 이전에는 `expire()`(`EXPIRED`) + 회원 카트 `extendLock(now+20분)`이었으나 락 이전으로 변경됨.)

## 근거

- 소유자를 nullable `buyerId` + `guestToken`로 표현하면 단일 테이블에서 회원/게스트를 함께 다룰 수 있어 락/만료 로직을 그대로 재사용한다.
- `CartOwner` 추상화로 회원·게스트 진입점을 분리하면서 핵심 로직 중복을 없앤다.
- 병합을 동기 이벤트 리스너로 같은 트랜잭션에서 처리하면, 로그인 성공과 카트 병합이 원자적으로 커밋/롤백되어 부분 병합 상태가 남지 않는다.
- 이벤트 타입을 cart에 두어 auth → cart 단방향 의존만 생기고, 도메인 경계(직접 의존 금지)를 깨지 않는다.

## 트레이드오프 / 한계

- 게스트 토큰은 클라이언트(헤더)가 보관하므로 토큰을 잃으면 게스트 카트에 다시 접근할 수 없다(만료까지 락만 남고 lazy 회수됨).
- 병합이 동기·같은 트랜잭션이라 auth 로그인 경로에 cart 병합 비용이 더해진다. 게스트 항목 수가 적어 현재는 문제되지 않으나, 트래픽 증가 시 비동기(`AFTER_COMMIT` + 보상) 전환을 검토한다.
- 수량 컬럼이 없어 "같은 상품 N개"를 표현할 수 없다(재고 1점 모델 전제). 다중 수량이 필요해지면 스키마 확장이 필요하다.
- `guest_token`은 인덱스가 있으나 유니크 제약은 아니다(만료/삭제 카트가 같은 토큰을 가질 수 있어 최신 활성 1건을 조회).

## 향후 과제

- 트래픽 증가 시: 병합을 비동기 이벤트로 분리하고 실패 보상 로직을 둔다.
- 게스트 토큰 회전·만료 정책(쿠키 TTL 등) 및 익명 카트 GC 스케줄러 도입 검토.
