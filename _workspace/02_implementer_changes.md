# 02 — backend-implementer 변경 기록 (게스트 장바구니 + 회원 전환 병합)

상태: 구현 완료. `./mvnw -o compile` **BUILD SUCCESS** (테스트 코드 미작성 — test-author 담당).

## 변경/신규 파일

### cart 도메인
- (수정) `cart/entity/Cart.java`
  - `buyerId` `@Column(name = "buyer_id")` nullable화(기존 `nullable=false` 제거).
  - 신규 `@Column(name = "guest_token", length = 100) String guestToken`.
  - `@Table`에 인덱스 `idx_cart_guest_token (guest_token)` 추가.
  - `@Builder` 생성자에 `guestToken` 추가.
  - 신규 정적 팩토리 `createForGuest(String guestToken, LocalDateTime expiresAt)`.
  - 신규 메서드 `assignToBuyer(Long buyerId)` — buyerId 세팅 + guestToken=null + updatedAt 갱신(re-own).
  - 기존 `create(buyerId, expiresAt)` / `extendLock` / `expire` / `delete` / `isActiveAt` 유지.
- (수정) `cart/entity/CartProduct.java`
  - `buyerId` `@Column(name = "buyer_id")` nullable화.
  - 신규 정적 팩토리 `createForGuest(Long cartId, Long productId)` (buyerId=null).
  - 신규 메서드 `assignToBuyerAndCart(Long buyerId, Long cartId)` — 병합 시 항목 소유/소속 카트 이동.
  - 유니크 제약 `uk_cart_product_cart_id_product_id` 유지.
- (신규) `cart/service/CartOwner.java` — `sealed interface CartOwner permits BuyerOwner, GuestOwner`; 중첩 record `BuyerOwner(Long buyerId)`, `GuestOwner(String token)`.
- (수정) `cart/service/CartService.java` — 핵심 로직을 `CartOwner` 기준으로 재작성.
  - 회원 public 메서드(`getCart/addProduct/deleteCart/deleteProduct(Long buyerId, ...)`)는 시그니처/동작 무변경, 내부에서 `BuyerOwner`로 위임. `addProduct`의 `validateBuyer` 위치 유지.
  - 신규 게스트 public 메서드: `getGuestCart(String)`, `addGuestProduct(String, CartProductAddRequest)`, `deleteGuestCart(String)`, `deleteGuestProduct(String, Long)`.
  - 토큰 없는 게스트 담기 시 `TokenGenerator.nextToken()`으로 신규 발급(생성자 주입 `TokenGenerator` 추가).
  - owner 분기 헬퍼: `findActiveCart`, `getOwnerCart`, `newCart`, `newCartProduct`, `emptyCartResponse`/`emptyGuestCartResponse`. 락 충돌 판정(`assertProductNotLockedByOtherCart`)은 cartId 기준 그대로 — 회원/게스트 무관.
  - 게스트는 cartId 라우트가 없어 항상 `NEW_CART_ID(0)` 진입 → 토큰 기준 최신 활성 카트 재사용/생성.
- (신규) `cart/service/CartMergeService.java` — `@EventListener @Transactional onMemberAuthenticated(MemberAuthenticatedEvent)`. 동기 리스너로 발행 트랜잭션 안에서 병합.
  - (a) 토큰으로 게스트 활성 카트 로드, 없거나 항목 없으면 no-op.
  - (b) 회원 활성 카트 없으면 게스트 카트 `assignToBuyer` + 항목 `assignToBuyerAndCart`(re-own, 상품 상태 유지).
  - (c) 회원 활성 카트 있으면 게스트 항목을 회원 카트로 이동(중복 productId는 게스트 행 delete로 1개 유지, 상품 계속 RESERVED), 게스트 카트 `expire()`, 회원 카트 `extendLock(now+20분)`.
- (신규) `cart/event/MemberAuthenticatedEvent.java` — `record MemberAuthenticatedEvent(Long buyerId, String guestToken)`. cart 패키지 소유(경계).
- (신규) `cart/controller/GuestCartController.java` — `/api/guest/carts`, `Guest-Token` 헤더(`required=false`).
- (수정) `cart/api/response/CartResponse.java` — `String guestToken` 필드 추가(record, buyerId 다음 위치). 회원 응답은 null, 게스트 응답에 토큰 포함.
- (수정) `cart/repository/CartRepository.java` — 파생 메서드 `findFirstByGuestTokenAndStatusOrderByCreatedAtDesc(String, CartStatus)` 추가.

### auth 도메인 (cart import = 이벤트 타입 1개만)
- (수정) `auth/api/request/BuyerSignupRequest.java` — 선택 필드 `String guestCartToken`(검증 없음) 추가.
- (수정) `auth/api/request/LoginRequest.java` — 선택 필드 `String guestCartToken` 추가.
- (수정) `auth/service/dto/GoogleAuthorizationContext.java` — record 마지막 인자로 `String guestCartToken` 추가.
- (수정) `auth/service/AuthService.java`
  - `ApplicationEventPublisher eventPublisher` 주입.
  - signup/login 진입에서 `normalizeOptionalText(request.guestCartToken())`로 context 적재. seller signup은 null.
  - `publishGuestCartMerge(buyerId, token)` 헬퍼: 토큰이 있으면 `MemberAuthenticatedEvent` 발행, blank면 미발행.
  - BUYER 가입(`signupBuyer`)·BUYER 로그인(`login` BUYER 분기)에서 세션 발급 직후 발행. SELLER 분기는 미발행.
  - import: `com.woobeee.artmarketplace.cart.event.MemberAuthenticatedEvent`, `org.springframework.context.ApplicationEventPublisher`.
- (수정) `auth/service/RedisGoogleAuthorizationStateStore.java` — context 직렬화(`save`)/역직렬화(`find`)에 `guestCartToken` 라운드트립 추가. (signup/login에서 세팅한 토큰이 OAuth 콜백까지 살아남아야 하므로 필수. `Map.of` 9쌍 — 한도 내.)

## 새 이벤트 계약
- 타입: `com.woobeee.artmarketplace.cart.event.MemberAuthenticatedEvent`
- payload: `Long buyerId`, `String guestToken`
- 발행: `auth.AuthService` (BUYER 가입/로그인 성공 + 토큰 non-blank일 때만). SELLER 미발행.
- 수신: `cart.CartMergeService#onMemberAuthenticated` (`@EventListener` 동기, 발행 트랜잭션 내 실행 → 세션 발급과 병합 원자성 보장).
- 방향: auth → cart 단방향. auth는 이 이벤트 타입과 `ApplicationEventPublisher`만 의존(cart service/repo/entity import 없음). cart → auth 기존 `BuyerRepository` 의존 유지.

## 새 엔드포인트 시그니처 (`/api/guest/carts`, `Guest-Token` 헤더, 모두 `ApiResponse<CartResponse>`)
- `GET  /api/guest/carts` — 헤더 없으면 빈 카트 반환(생성 안 함).
- `POST /api/guest/carts` (201, body `CartProductAddRequest{productId}`) — 헤더 없으면 신규 토큰 발급, 응답 `guestToken`에 반환.
- `DELETE /api/guest/carts` — 카트 삭제(상품 락 해제).
- `DELETE /api/guest/carts/products/{productId}` — 상품 삭제(락 해제).

## guest_token 컬럼 length 결정값
- **`VARCHAR(100)`**. `UuidTokenGenerator.nextToken()`는 UUID 문자열(36자)이라 충분한 여유. schema-doc-keeper 인계.

## CartResponse 변경 여부
- **변경됨**: `buyerId` 뒤에 `String guestToken` 필드 1개 추가. 프론트/직렬화 영향 있음(NON_NULL 미적용 record라 게스트=값 / 회원=null 직렬화).

## schema-doc-keeper 인계 (DDL/문서는 미수정)
| 테이블 | 컬럼 | 변경 |
| --- | --- | --- |
| `cart` | `buyer_id` | NOT NULL 제거 |
| `cart` | `guest_token` | `VARCHAR(100)` nullable 추가 + 인덱스 `idx_cart_guest_token` |
| `cart_product` | `buyer_id` | NOT NULL 제거 |
- 엔티티 매핑에 인덱스를 선언했으므로 `_ddl.sql` 스냅샷에 인덱스 포함 권장.
- `SchemaValidationTest` 통과를 위해 위 3개 DDL 반영 필요.

## 미해결 이슈 / 주의
- 테스트 미작성(test-author 담당). 컴파일만 검증함.
- DDL/문서 미수정(schema-doc-keeper 담당). 스키마 반영 전 `ddl-auto=validate` 테스트는 실패할 수 있음.
- 회원 동작(CART-AC-01~14) 시그니처·로직 무변경 유지. 단 `CartResponse`에 필드가 추가되어 직렬화 형태가 바뀌므로, 기존 응답 형태를 정확히 검증하는 테스트가 있으면 갱신 필요(test-author 참고).
- `front/` 타입: 게스트 카트 사용 시 `CartResponse.guestToken` 신규 필드 — 프론트 작업자(필요 시) 참고.
