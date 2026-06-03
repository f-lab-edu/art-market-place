# 구현 계획 — 게스트 장바구니 + 회원 전환 시 자동 병합

- 입력 설계: `_workspace/00_design.md`
- spec: `docs/superpowers/specs/2026-06-03-cart-guest-merge-design.md`
- AC: `docs/cart/PRD.md` (CART-AC-15 ~ CART-AC-22)

## 변경 파일 목록 (도메인·파일 단위)

### cart 도메인
- (수정) `cart/entity/Cart.java` — `buyerId` nullable화, `guestToken` 컬럼 추가, 게스트용 정적 팩토리(`createForGuest(token, expiresAt)`), re-own/만료 등 병합 보조 메서드(`assignToBuyer(buyerId)` 등).
- (수정) `cart/entity/CartProduct.java` — `buyerId` nullable화, 게스트용 정적 팩토리(`createForGuest(cartId, productId)`), `assignToBuyerAndCart(buyerId, cartId)` 보조 메서드.
- (신규) `cart/service/CartOwner.java` — sealed interface + `BuyerOwner(Long buyerId)` / `GuestOwner(String token)` record.
- (수정) `cart/service/CartService.java` — 핵심 메서드를 `CartOwner` 기준으로 재작성. 회원/게스트 진입 메서드를 owner로 위임. 게스트 토큰 발급(`TokenGenerator`) 및 응답 매핑 포함.
- (신규) `cart/service/CartMergeService.java` — 병합 로직(3분기). `MemberAuthenticatedEvent`의 동기 리스너 보유.
- (신규) `cart/event/MemberAuthenticatedEvent.java` — `record MemberAuthenticatedEvent(Long buyerId, String guestToken)` (cart 도메인에 두어 auth가 cart를 import하지 않게 함; auth는 이 이벤트 타입만 의존).
- (신규) `cart/controller/GuestCartController.java` — `/api/guest/carts` 4개 엔드포인트, `Guest-Token` 헤더 처리, `GuestOwner` 매핑.
- (수정) `cart/api/response/CartResponse.java` — `String guestToken` 필드 추가(회원 응답 null).
- (수정) `cart/repository/CartRepository.java` — 게스트 카트 조회 파생 메서드 추가(`findFirstByGuestTokenAndStatusOrderByCreatedAtDesc`).

> 참고: `MemberAuthenticatedEvent`를 cart 패키지에 두면 auth → cart 단방향(이벤트 타입 의존)이 자연스럽다. 공통 위치(`_common`)에 둘 수도 있으나, payload가 cart 병합 전용이므로 cart 소유로 한다. backend-implementer가 import 방향만 단방향 유지하면 됨.

### auth 도메인
- (수정) `auth/api/request/BuyerSignupRequest.java` — 선택 필드 `String guestCartToken` 추가(검증 없음, nullable).
- (수정) `auth/api/request/LoginRequest.java` — 선택 필드 `String guestCartToken` 추가.
- (수정) `auth/service/dto/GoogleAuthorizationContext.java` — `String guestCartToken` 필드 추가(record 마지막 인자).
- (수정) `auth/service/AuthService.java` — `signupBuyer`/`login` 진입에서 토큰을 context에 적재. `completeGoogleAuthorization`(또는 BUYER 분기 세션 발급 직후)에서 `ApplicationEventPublisher`로 `MemberAuthenticatedEvent` 발행. SELLER 분기는 미발행.

### 테스트 (test-author 담당, 여기서는 대상만 명시)
- (수정) `CartServiceTest` — CART-AC-15~18.
- (신규) `CartMergeServiceTest` — CART-AC-19~22.
- `SchemaValidationTest` — nullable + guest_token 통과(schema-doc-keeper 스키마 갱신 후).

## 도메인 경계 영향

- 새 의존은 **auth → cart 단방향**, **Spring `ApplicationEvent`로만** 연결.
- auth는 cart의 service/repository/entity를 import하지 않는다. 오직 `MemberAuthenticatedEvent` 타입과 `ApplicationEventPublisher`만 사용.
- 이벤트: `MemberAuthenticatedEvent{Long buyerId, String guestToken}`. cart의 `CartMergeService`가 리스너 보유.
- 리스너는 **동기**로 콜백 트랜잭션 안에서 실행(`@TransactionalEventListener(phase = BEFORE_COMMIT)` 또는 동기 `@EventListener`)해 병합 원자성 보장. (backend-implementer가 둘 중 하나로 결정하되 같은 트랜잭션 보장 필수.)
- cart → auth 기존 의존(`BuyerRepository` 사용)은 유지(역방향 신설 없음).
- `guestCartToken`이 null/blank이면 발행하지 않거나 리스너에서 no-op.

## 스키마 변경 항목 (schema-doc-keeper 인계용)

| 테이블 | 컬럼 | JPA 매핑 | DDL | 문서 위치 |
| --- | --- | --- | --- | --- |
| `cart` | `buyer_id` | `@Column(nullable = true) Long buyerId` (기존 `nullable=false` 제거) | `ALTER TABLE cart ALTER COLUMN buyer_id DROP NOT NULL` | `docs/_ddl.sql` cart 정의, `docs/cart/adr/ADR-002-guestcart.md` |
| `cart` | `guest_token` | `@Column(name = "guest_token", length = 100) String guestToken` (nullable) + 인덱스 | `ALTER TABLE cart ADD COLUMN guest_token VARCHAR(100)`; `CREATE INDEX idx_cart_guest_token ON cart (guest_token)` | `docs/_ddl.sql`, ADR-002 |
| `cart_product` | `buyer_id` | `@Column(nullable = true) Long buyerId` | `ALTER TABLE cart_product ALTER COLUMN buyer_id DROP NOT NULL` | `docs/_ddl.sql`, ADR-002 |

- 인덱스 정의는 엔티티 `@Table(indexes = @Index(name = "idx_cart_guest_token", columnList = "guest_token"))`로 두는 것을 권장(ddl-auto=validate에서 인덱스는 강제 검증 대상 아니나 DDL 스냅샷과 일관성 유지).
- `guest_token` 길이는 `TokenGenerator` 출력 길이에 맞춰 결정(여유 있게 100). backend-implementer가 실제 토큰 길이 확인 후 schema-doc-keeper와 합의.
- `cart_product`의 기존 유니크 제약 `uk_cart_product_cart_id_product_id`는 유지(병합 중복 처리 전제).
- 신규 ADR: `docs/cart/adr/ADR-002-guestcart.md` (게스트 소유 모델 + 병합 정책 + auth↔cart 이벤트 결정).
- `docs/ARCHITECTURE.md`에 cart↔auth 이벤트 흐름 추가.

## 구현 순서 (의존 순서) + 각 단계 완료 판정 기준

| 단계 | 작업 | 완료 판정 기준 |
| --- | --- | --- |
| 1 | `CartOwner` sealed interface + record 추가 | 컴파일 통과, 두 구현체 존재 |
| 2 | `Cart`/`CartProduct` 엔티티 nullable화 + guestToken + 게스트 팩토리/병합 보조 메서드 | 컴파일 통과 |
| 3 | 스키마 갱신(schema-doc-keeper): DDL + `_ddl.sql` + ADR-002 | `SchemaValidationTest`가 새 매핑으로 통과 |
| 4 | `CartRepository`에 게스트 조회 메서드 추가 | 파생 메서드 컴파일 통과 |
| 5 | `CartService`를 `CartOwner` 기준으로 재작성(회원 동작 무회귀 + 게스트 동작) | 기존 CART-AC-01~14 회귀 없음, CART-AC-15~18 테스트 통과 |
| 6 | `CartResponse.guestToken` + `GuestCartController` | 게스트 엔드포인트 통합/단위 동작, 토큰 발급·반환 확인 |
| 7 | `MemberAuthenticatedEvent` + `CartMergeService` 리스너 | CART-AC-19~21 `CartMergeServiceTest` 통과 |
| 8 | auth 요청/Context/AuthService 이벤트 발행(BUYER 발행, SELLER 미발행) | CART-AC-22 통과, auth 기존 테스트 회귀 없음 |
| 9 | 전체 검증 | `./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate` 통과, `cd front && npm run build` 통과 |

## 신규 AC ID 목록

- 게스트: CART-AC-15, CART-AC-16, CART-AC-17, CART-AC-18 → `CartServiceTest`
- 병합: CART-AC-19, CART-AC-20, CART-AC-21, CART-AC-22 → `CartMergeServiceTest`

> 주의: 원 설계는 "CART-AC-13부터"라 했으나 13·14는 기존 `cartId=0` 조회 AC에 이미 사용 중이다. 마지막 번호(14) 다음인 **15부터** 부여했다.
