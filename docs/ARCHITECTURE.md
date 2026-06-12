# ARCHITECTURE

`art-market-place`는 Spring Boot 백엔드와 Next.js 프론트엔드를 같은 레포지토리에 둔 단일 저장소 구조다.

## 상위 구조

```text
art-market-place
|-- src/                  Spring Boot 백엔드
|-- front/                Next.js 프론트엔드
|-- docs/                 제품/아키텍처/기술결정 문서
|-- .claude/              project 범위 claude 스킬, 설정
|-- .docker-compose/      로컬 PostgreSQL, Redis, Kafka, MinIO 구성
`-- pom.xml               백엔드 Maven 설정
```

## 백엔드 모듈

### `auth`

회원가입, 로그인, Google OAuth callback, 토큰 발급/재발급을 담당한다.

- Controller: `AuthController`, `TokenGenerateController`, `BuyerAddressController`, `SellerAddressController`
- Service: `AuthService`, `TokenService`, `AddressService`, Google OAuth 관련 client/store
- Repository: `BuyerRepository`, `SellerRepository`, `AddressRepository`
- Entity: `Buyer`, `Seller`, `Address`, `MemberType`, `OwnerType`
- Token: `TokenGenerator`, `TokenStore`, Redis 기반 구현

### `product`

상품 목록 조회, 상품 등록과 상품 이미지 업로드/복구를 담당한다.

- Controller: `ProductController`
- Service: `ProductService`, `ProductImageStorageService`
- Repository: 단순 CRUD는 Spring Data JPA, 커스텀 목록 조회는 로우 쿼리(Native SQL, 기존 QueryDSL fragment는 마이그레이션 대상)
- Entity: `Product`, `ProductImage`, `ProductTag`, `Tag`
- Event: 이미지 등록 후 스토리지 이동 처리를 위한 이벤트 리스너
- Storage: S3 호환 스토리지 설정과 Presigned URL 생성

### `cart`

구매자(회원) 및 게스트(비회원) 장바구니, 장바구니 상품 추가/삭제를 담당한다. **담기는 상품을 예약하지 않으며 카트는 만료 없는 보관소다**(C-1에서 예약 락을 order로 이전).

- Controller: `CartController`(회원 `/api/buyers/{buyerId}/carts/{cartId}`), `GuestCartController`(게스트 `/api/guest/carts`, `Guest-Token` 헤더)
- Service: `CartService`(소유자 추상화 `CartOwner` = `BuyerOwner`|`GuestOwner` 기준 동작), `CartMergeService`(회원 전환 시 병합)
- Repository: `CartRepository`, `CartProductRepository`
- Entity: `Cart`(`buyerId` nullable + `guestToken`, `expires_at`는 미사용·스키마 호환용), `CartProduct`(`buyerId` nullable), `CartStatus`(`ACTIVE`/`DELETED` 사용, `EXPIRED` 미사용)
- Event: `MemberAuthenticatedEvent{buyerId, guestToken}`(cart 소유) — auth가 발행, `CartMergeService`가 수신
- 담기: `cart_product` 행을 생성만 하고 상품 상태는 바꾸지 않는다(예약 없음). 활성 카트는 `status=ACTIVE`만으로 결정한다. 상품 예약(20분)은 order 도메인이 수행한다.
- 상세: `docs/cart/adr/ADR-001-usercart.md`(예약 락 — **order로 이전됨**), `docs/cart/adr/ADR-002-guestcart.md`(게스트 소유 모델·병합·이벤트).

### `order`

구매자의 주문 생성(장바구니/바로주문 2경로), 결제 내부 상태 전이, 주문 내역 조회, 취소(환불 포함)와 **주문 시점 상품 예약 락(20분)**을 담당한다.

- Controller: `OrderController`(`/api/buyers/{buyerId}/orders`)
- Service: `OrderService`(생성/결제확인/목록/상세/취소/lazy 만료)
- Repository: `OrderRepository`, `OrderItemRepository`. 목록/상세 조인은 네이티브 SQL(IN 배치, N+1 없음), 소유자 단건은 JPA 파생 메서드. 동일 상품 점유 검사는 `order_items ⋈ orders WHERE status IN (PENDING, PAID)` 네이티브 쿼리.
- Entity: `Order`(배송지 5컬럼 스냅샷 + `total_amount` + `toss_order_id` UNIQUE + `reservation_expires_at`), `OrderItem`(상품 스냅샷 `product_name`/`price`, `quantity=1`), `OrderStatus`(`PENDING`/`PAID`/`CANCELED`/`REFUNDED`/`EXPIRED`)
- 도메인 경계: order → {product, cart, auth} 단방향. 타 도메인 엔티티 import 없이 `ProductService`/`CartService`/`AddressService` 공개 메서드와 `BuyerRepository`만 동기 호출(설계상 신규 ApplicationEvent 없음). 상품 전이는 호출 트랜잭션에 합류해 주문과 원자적으로 커밋/롤백. 외부 PG는 `TossPaymentClient`(`TossPaymentRestClient`, `config/TossPaymentProperties`)로만 호출(C-2).
- 상세: `docs/order/adr/ADR-001-orderstatemachine.md`(상태 머신), `docs/order/adr/ADR-002-lockmigration.md`(cart→order 락 이전), `docs/order/adr/ADR-003-domainboundary.md`(도메인 경계·동기 호출), `docs/order/adr/ADR-004-toss.md`(토스 실연동: 결제위젯+서버 confirm, 단일 진입점·금액 3자 검증·멱등).

### `blog`

게시글, 카테고리, 댓글, 좋아요 기능을 담당한다.

- Controller: `PostController`, `CategoryController`, `CommentController`, `LikeController`
- Service: 각 도메인별 interface/implementation 분리
- Repository: 단순 CRUD는 Spring Data JPA, 검색/집계 조회는 로우 쿼리(Native SQL, 기존 QueryDSL fragment는 마이그레이션 대상)
- Entity: `Post`, `Category`, `Comment`, `Like`
- Support: 페이징, Redis 지원, 업로드 진행 스트림

### `_common`

공통 요청 처리와 필터를 둔다.

- `AccessTokenLoginIdHeaderFilter`: access token 기반 loginId 헤더 주입
- `MutableHttpServletRequest`: 요청 헤더 조작을 위한 wrapper
- `CorsConfig`: `/api/**` 요청에 대해 로컬 프론트 개발 서버와 운영 도메인의 CORS를 허용
- `QuerydslConfig`: 기존 QueryDSL 조회용 `JPAQueryFactory` 제공. 로우 쿼리 마이그레이션 완료 후 제거 예정(ADR-001).

## 데이터 저장소

- PostgreSQL: JPA 영속성 저장소
- Redis: 토큰, OAuth state, 세션/캐시성 데이터
- S3/MinIO: 상품 이미지와 블로그 첨부 파일 저장소

## 쿼리 구현 규칙

- 단순 조회는 Spring Data JPA 파생 메서드로 유지한다.
- 그 외 모든 커스텀 조회(동적 조건, 검색, 집계, 조인/서브쿼리, 목록)는 로우 쿼리(Native SQL)로 작성한다. QueryDSL은 더 이상 사용하지 않으며 기존 fragment는 마이그레이션 대상이다.
- 로우 쿼리는 N+1을 해결한 형태(조인 일괄 조회 또는 식별자 배치 IN 조회)로 작성하고, 값은 바인딩 파라미터로만 주입한다.
- 상세 정책: `docs/_global/adr/ADR-001-postgresql.md`.

## 주요 흐름

### 인증 흐름

1. 클라이언트가 회원가입 또는 로그인 authorization 생성을 요청한다.
2. 서버가 Google authorization URL과 state를 발급한다.
3. Google callback에서 code/state를 검증한다.
4. 서버가 회원 정보를 확인하고 access/refresh token을 발급한다.
5. refresh token은 device, IP 정보와 함께 저장소에서 검증한다.

### 회원 배송지 흐름 (auth 도메인)

1. 모든 회원(buyer/seller)이 역할별 경로 `/api/{buyers|sellers}/{ownerId}/addresses`로 배송지를 CRUD하고 기본배송지를 지정한다.
2. `BuyerAddressController`/`SellerAddressController`는 경로(`ownerType`)만 다른 얇은 래퍼로, 공통 `AddressService`에 `ownerType=BUYER`/`SELLER`를 고정 위임한다. 소유자는 `(ownerId Long, ownerType BUYER|SELLER)` 복합으로 식별한다.
3. 목록 조회는 소유자 필터 + 기본배송지 우선·최신순 정렬을 단일 네이티브 SQL로 처리한다(루프 단건 조회 없이 N+1 없음). 소유자 일치 단건/존재 확인은 JPA 파생 메서드를 쓴다.
4. 기본배송지 불변식은 동일 트랜잭션에서 유지한다: 첫 배송지는 자동 기본, 새 기본 지정 시 기존 기본 해제(회원당 정확히 1개), 기본 삭제 시 남은 것 중 가장 최근 것을 기본으로 승격한다.
5. 다른 회원 소유 또는 미존재 `addressId` 접근은 `ResponseStatusException(404)`로 거절하고 `AuthRestControllerAdvice`가 일관된 응답으로 매핑한다. 도메인 경계: auth 내부에서 완결하며 auth → 타 도메인 신규 의존은 없다. 주문(order)이 체크아웃 시 본인 배송지를 `AddressService.get(BUYER, ...)`로 조회해 스냅샷 복사하므로 의존 방향은 order → auth 단방향이다.

### 상품 이미지 흐름

1. 클라이언트가 이미지 업로드용 Presigned URL을 요청한다.
2. 클라이언트가 temp 경로에 직접 업로드한다.
3. 상품 등록 시 temp image key를 함께 전달한다.
4. 트랜잭션 커밋 이후 이미지가 상품 경로로 이동된다.
5. 실패한 이미지 이동은 복구 API로 재시도한다.

### 상품 목록 흐름

1. 클라이언트가 `GET /api/products`로 page, size, q, artist, tag 조건을 전달한다.
2. 서버는 active 상품만 최신순으로 조회한다.
3. q 조건은 상품명, 상품설명, 상품 치수/형태/재료, 판매자 nickname, 태그명 기준으로 통합 검색한다.
4. artist 조건은 판매자 nickname 기준으로 필터링하고, tag 조건은 태그명 기준으로 필터링한다.
5. 상품 이미지, 태그, 판매자 nickname을 batch 조회해 목록 응답으로 조합한다.
6. 이미지 object key는 보관용으로 유지하고, 브라우저 렌더링에는 S3/MinIO presigned download URL을 내려준다.

### 장바구니 흐름 (C-1 이후: 예약 없는 보관소)

1. 클라이언트가 `POST /api/buyers/{buyerId}/carts/{cartId}`와 `productId`로 장바구니 상품 추가를 요청한다.
2. `cartId`가 `0`이면 구매자의 활성(`status=ACTIVE`) 장바구니를 재사용하거나 새 장바구니를 생성한다.
3. 서버는 구매자 존재·활성 여부를 확인한다. **담기는 상품 상태를 바꾸지 않으며(예약 없음), 가용성/동시 점유 검증은 하지 않는다**(주문 시점으로 이전).
4. 추가 성공 시 `cart_product` 행만 생성한다. 카트는 만료되지 않으며 `expiresAt` 연장/만료 청소가 없다.
5. 장바구니 삭제 시 상태를 `DELETED`로 바꾸고 담긴 항목을 제거한다(상품 상태 불변). 장바구니 상품 삭제 시 해당 `cart_product`만 제거한다(상품 상태 불변).

### 게스트 장바구니 흐름

1. 비회원은 `/api/guest/carts`(`Guest-Token` 헤더)로 장바구니를 사용한다. 서비스는 `CartOwner`(`GuestOwner`) 기준으로 회원과 동일한 담기/조회 로직을 공유한다(예약·락 없음).
2. 첫 담기에서 `Guest-Token`이 없으면 서버가 `TokenGenerator`로 불투명 토큰을 발급하고 게스트 카트(`buyer_id=null`, `guest_token`)를 생성해 응답 `guestToken`으로 반환한다.
3. 이후 요청은 같은 토큰의 최신 활성 카트를 재사용한다.

### 주문 흐름 (order 도메인, C-1 + C-2 토스 연동)

1. 구매자가 장바구니 주문(`POST /api/buyers/{buyerId}/orders`, body `addressId`) 또는 바로 주문(`POST .../orders/direct`, body `productId`+`addressId`)을 요청한다.
2. 서버는 buyer 존재·활성을 확인하고(아니면 404), 주문 대상 상품(장바구니 항목 전체 또는 단일 상품)을 모은다. 장바구니가 비었으면 `400`.
3. 각 상품이 `ACTIVE` 가용 상태가 아니면 `400`. 동일 상품이 다른 `PENDING`/`PAID` 주문에 이미 잡혀 있으면 `409 Conflict`(`order_items ⋈ orders` 네이티브 점유 검사).
4. 선택한 본인 배송지(`AddressService.get(BUYER, ...)`)를 주문에 스냅샷 복사한다(미존재/타인 소유 시 404). 각 상품을 `ACTIVE→RESERVED`로 전이하고, `tossOrderId` 발급·`totalAmount` 서버 계산·`reservationExpiresAt = now+20분`으로 `PENDING` 주문과 `OrderItem`(상품 스냅샷)을 저장한다. 장바구니 주문은 성공 시 카트를 비운다.
5. 결제 승인(`POST .../orders/{orderId}/payments/confirm`, body `paymentKey`+`amount`)은 C-2에서 토스 실연동이다(ADR-004): 예약 만료면 토스 호출 전 `EXPIRED` 처리 후 `410 Gone`, 이미 `PAID`면 토스 **무호출** 멱등, `PENDING` 아니면 `409`, 요청 `amount != totalAmount`면 토스 호출 전 `400`. 사전 검증 통과 시 `TossPaymentClient.confirm`(`POST /v1/payments/confirm`)을 동기 호출해 성공(status `DONE`)하고 응답 `amount`도 `totalAmount`와 일치(금액 3자 일치)한 경우에만 `PENDING→PAID` + 상품 `RESERVED→SOLD_OUT` + `paidAt` 기록. 토스 실패·응답 금액 불일치는 `400`(`TossPaymentException`)으로 거부하고 미전이.
6. 목록(`GET .../orders`, 최신순·항목 IN 배치)·상세(`GET .../orders/{orderId}`)·취소(`POST .../orders/{orderId}/cancel`)를 제공한다. 취소는 `PENDING→CANCELED`(토스 무호출, 상품 해제) 또는 `PAID→REFUNDED`(`TossPaymentClient.cancel`(`POST /v1/payments/{paymentKey}/cancel`)을 먼저 호출해 성공 시에만 상품 `SOLD_OUT→ACTIVE` 복구, 실패 시 `400` 미전이), 종결 상태면 `409`.
7. **lazy 만료**: 주문 접근(목록/상세/취소/결제) 진입 시 `PENDING`이고 `now > reservationExpiresAt`인 주문을 `EXPIRED`로 전이하고 상품 예약을 해제한다(별도 스케줄러 없음, cart 만료 패턴 차용).
8. 도메인 경계: order → product/cart/auth는 각 도메인의 **공개 서비스 메서드 동기 호출**로만 연결되며(엔티티 import 금지), 상품 전이는 주문 트랜잭션에 합류해 원자적으로 커밋/롤백된다. 외부 PG(토스)는 order 내부의 **`TossPaymentClient`(Spring `RestClient`) 단일 진입점**으로만 호출하고, 토스 응답/에러는 `TossPaymentException`(order 예외)으로 매핑해 토스 타입이 타 도메인으로 새지 않게 한다(ADR-004).

### 회원 전환 시 카트 병합 흐름 (cart ↔ auth 이벤트)

1. 게스트가 BUYER로 로그인/회원가입할 때 `guestCartToken`을 함께 전달하면, auth는 토큰을 `GoogleAuthorizationContext`에 적재해 OAuth 콜백까지 유지한다.
2. `auth.AuthService`는 BUYER 세션 발급 직후 토큰이 non-blank이면 `MemberAuthenticatedEvent{buyerId, guestToken}`를 발행한다. SELLER 분기는 발행하지 않는다.
3. `cart.CartMergeService`가 **동기** 리스너로 발행 트랜잭션 안에서 병합을 수행해 로그인과 병합을 원자적으로 처리한다. 회원 카트가 없으면 게스트 카트를 re-own, 있으면 union(중복 1개 유지, 게스트 카트 `EXPIRED`, 회원 카트 락 연장)한다.
4. 도메인 경계: 의존은 **auth → cart 단방향**이며 Spring `ApplicationEvent`로만 연결된다. 이벤트 타입은 cart가 소유하고 auth는 그 타입과 `ApplicationEventPublisher`만 import한다(cart의 service/repo/entity 미사용). cart → auth 기존 `BuyerRepository` 의존은 유지된다.

### 블로그 흐름

1. 게시글은 카테고리, 검색어, 페이징 조건으로 조회한다.
2. 상세 조회는 locale과 로그인 정보를 반영한다.
3. 댓글은 댓글/대댓글 구조를 지원한다.
4. 좋아요는 로그인 사용자 기준으로 등록/취소한다.

## 검증과 안전장치

- `spring.jpa.properties.hibernate.hbm2ddl.auto=validate`를 기본으로 사용한다.
- Harness 실행 시 `.codex/settings.json`의 validation 명령을 강제 실행한다.
- `SchemaValidationTest`는 JPA 매핑과 실제 PostgreSQL 스키마 불일치를 감지하기 위한 전용 테스트다.
- 엔티티 변경은 DB 스키마 변경으로 간주하며, 문서와 마이그레이션 계획을 함께 갱신해야 한다.
