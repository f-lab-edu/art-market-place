# 03 — test-author 커버리지 (게스트 장바구니 + 회원 전환 병합)

상태: 작성 완료. `./mvnw -o test -Dtest=CartServiceTest,CartMergeServiceTest` → **BUILD SUCCESS** (15 tests, 0 fail).
회귀 확인: `AuthServiceTest, AuthControllerTest, CartControllerTest` → **BUILD SUCCESS** (11 tests, 0 fail).

## 신규 AC ↔ 테스트 매핑

| AC ID | 테스트 클래스 · 메서드 | 핵심 단언 |
| --- | --- | --- |
| CART-AC-15 | `CartServiceTest#addGuestProductWithoutTokenCreatesGuestCartReservesProductAndReturnsIssuedToken` | 토큰 없는 게스트 담기 → `tokenGenerator.nextToken()` 발급, 게스트 카트 저장(buyerId=null), `CartResponse.guestToken` 반환, 상품 `RESERVED`, 항목 buyerId=null |
| CART-AC-16 | `CartServiceTest#addGuestProductWithExistingTokenReusesActiveCartWithoutCreating` | 기존 토큰 활성 카트 재사용 → `cartRepository.save` never, `tokenGenerator.nextToken` never, 동일 cartId/guestToken 반환, 상품 `RESERVED` |
| CART-AC-17 | `CartServiceTest#addGuestProductExpiresOldGuestCartAndReleasesReservedProducts` | 만료 게스트 카트 진입 → 카트 `EXPIRED`, 담겼던 상품 `ACTIVE` 복구 (lazy expireOldCarts) |
| CART-AC-18 | `CartServiceTest#addGuestProductFailsWhenProductIsLockedByAnotherActiveCart` | 동일 상품이 다른 활성 카트(회원)에 점유 → `409 CONFLICT` "Product is locked by another cart" |
| CART-AC-19 | `CartMergeServiceTest#onMemberAuthenticatedIsNoOpWhenGuestCartMissing`, `…IsNoOpWhenGuestCartIsEmpty` | 게스트 카트 없음/빈 카트 → 회원 카트 조회 never, 항목 delete never, 카트 상태 무변경(ACTIVE) |
| CART-AC-20 | `CartMergeServiceTest#onMemberAuthenticatedReOwnsGuestCartWhenNoMemberActiveCart` | 회원 활성 카트 없음 → guestCart.assignToBuyer(buyerId=1, guestToken=null, ACTIVE 유지), 항목 buyerId=1·cartId 유지, delete never |
| CART-AC-21 | `CartMergeServiceTest#onMemberAuthenticatedMovesGuestItemsIntoMemberCartKeepingDuplicatesOnce` | 회원 활성 카트 있음 → 고유 항목(99) 회원 카트로 이동(buyerId/cartId), 중복 항목(88) 게스트 행 `delete`, 게스트 카트 `EXPIRED`, 회원 카트 `ACTIVE` 락 now+20분 연장 |
| CART-AC-22 | `CartMergeServiceTest#onMemberAuthenticatedIsNoOpWhenTokenIsBlank` | 토큰 null/blank → 어떤 저장소도 미접근(`verifyNoInteractions`). SELLER 미발행과 동치인 병합 측 방어 검증 (아래 주석 참조) |

## CART-AC-22 커버리지 방식 (주의)

- **발행 분기(BUYER만 `MemberAuthenticatedEvent` 발행, SELLER 미발행)는 auth 도메인 소유**다. `AuthService#publishGuestCartMerge`는 토큰이 `StringUtils.hasText`일 때만 발행하고, `signupSeller`/`login`의 SELLER 분기는 호출하지 않는다.
- 이 발행 분기는 OAuth 콜백(`completeGoogleAuthorization`) 경로에서만 동작하며 단위 테스트로 직접 검증하려면 Google 토큰 교환·식별·세션 발급 전체를 목킹해야 해, 작업 지시대로 **CartMergeService 관점에서 "토큰 부재 시 병합 미수행(no-op)"** 으로 대체 검증했다.
- 즉 SELLER 경로에서 토큰이 병합 리스너에 도달하지 않는다(미발행)는 점을, 병합 측이 null/blank 토큰을 안전하게 no-op 처리함으로써 보강한다. SELLER 발행-억제 자체의 직접 단위 테스트는 미작성(auth qa/integration 백로그).

## 기존 테스트 보정 (컴파일 유지 목적, 동작 무변경)

구현이 production record 시그니처를 바꿔(기존 테스트 컴파일 깨짐) test-only 보정:

| 파일 | 변경 |
| --- | --- |
| `cart/service/CartServiceTest` | `@Mock TokenGenerator` 추가(`@InjectMocks` 생성자 의존성), `guestCartWithId` 헬퍼 추가 |
| `cart/controller/CartControllerTest` | `new CartResponse(...)` 에 `guestToken`(null) 인자 추가 — 7→8 args |
| `auth/.../AuthServiceTest`, `auth/.../AuthControllerTest` | `BuyerSignupRequest`/`LoginRequest`/`GoogleAuthorizationContext` 생성에 신규 선택 필드 `guestCartToken`(null) 인자 추가 |

## 미커버 AC / 백로그

- CART-AC-01~14 (회원 동작): 기존 `CartServiceTest`로 유지. 동작/시그니처 무변경.
- CART-AC-22 발행 측 직접 검증(SELLER 미발행 / BUYER 발행)은 미작성 — auth 도메인 통합/QA 영역.
- 게스트 컨트롤러(`GuestCartController`, `/api/guest/carts`, `Guest-Token` 헤더) 슬라이스 테스트는 미작성. 컨트롤러는 서비스 위임만 하므로 서비스 단위 테스트로 동작을 커버했고, 컨트롤러 슬라이스는 백로그.

## 발견한 구현 결함

- 없음. 15개 cart 테스트 + 11개 회귀 테스트 모두 통과. CartMergeService 병합 분기(a/b/c)와 게스트 서비스 경로 모두 AC대로 동작 확인.

## 주의 (qa-verifier 인계)

- 작성 테스트는 모두 Mockito 단위 테스트(DB 불필요)다.
- 전체 `./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate ...`는 schema-doc-keeper의 DDL 반영(`buyer_id` nullable, `guest_token` 컬럼+인덱스, `cart_product.buyer_id` nullable) 전에는 `SchemaValidationTest`에서 실패할 수 있음(구현자 인계 사항).
