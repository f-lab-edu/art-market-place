# ARCHITECTURE

`art-market-place`는 Spring Boot 백엔드와 Next.js 프론트엔드를 같은 레포지토리에 둔 단일 저장소 구조다.

## 상위 구조

```text
art-market-place
|-- src/                  Spring Boot 백엔드
|-- front/                Next.js 프론트엔드
|-- docs/                 제품/아키텍처/기술결정 문서
|-- scripts/              Harness 실행기와 검증 테스트
|-- .codex/               Codex 스킬과 Harness 검증 설정
|-- .docker-compose/      로컬 PostgreSQL, Redis, Kafka, MinIO 구성
`-- pom.xml               백엔드 Maven 설정
```

## 백엔드 모듈

### `auth`

회원가입, 로그인, Google OAuth callback, 토큰 발급/재발급을 담당한다.

- Controller: `AuthController`, `TokenGenerateController`
- Service: `AuthService`, `TokenService`, Google OAuth 관련 client/store
- Entity: `Buyer`, `Seller`, `Address`, `MemberType`
- Token: `TokenGenerator`, `TokenStore`, Redis 기반 구현

### `product`

상품 목록 조회, 상품 등록과 상품 이미지 업로드/복구를 담당한다.

- Controller: `ProductController`
- Service: `ProductService`, `ProductImageStorageService`
- Repository: 단순 CRUD는 Spring Data JPA, 커스텀 목록 조회는 QueryDSL fragment
- Entity: `Product`, `ProductImage`, `ProductTag`, `Tag`
- Event: 이미지 등록 후 스토리지 이동 처리를 위한 이벤트 리스너
- Storage: S3 호환 스토리지 설정과 Presigned URL 생성

### `cart`

구매자 장바구니, 장바구니 상품 추가/삭제, 상품 단위 임시 락을 담당한다.

- Controller: `CartController`
- Service: `CartService`
- Repository: `CartRepository`, `CartProductRepository`
- Entity: `Cart`, `CartProduct`, `CartStatus`
- Reservation: 장바구니 추가 성공 시 상품 상태를 `RESERVED`로 바꾸고, 활성 장바구니의 `expiresAt`을 기준으로 20분 예약을 관리한다.

### `blog`

게시글, 카테고리, 댓글, 좋아요 기능을 담당한다.

- Controller: `PostController`, `CategoryController`, `CommentController`, `LikeController`
- Service: 각 도메인별 interface/implementation 분리
- Repository: 단순 CRUD는 Spring Data JPA, 검색/집계 조회는 QueryDSL fragment
- Entity: `Post`, `Category`, `Comment`, `Like`
- Support: 페이징, Redis 지원, 업로드 진행 스트림

### `_common`

공통 요청 처리와 필터를 둔다.

- `AccessTokenLoginIdHeaderFilter`: access token 기반 loginId 헤더 주입
- `MutableHttpServletRequest`: 요청 헤더 조작을 위한 wrapper
- `CorsConfig`: `/api/**` 요청에 대해 로컬 프론트 개발 서버와 운영 도메인의 CORS를 허용
- `QuerydslConfig`: 커스텀 조회 구현에서 사용할 `JPAQueryFactory` 제공

## 데이터 저장소

- PostgreSQL: JPA 영속성 저장소
- Redis: 토큰, OAuth state, 세션/캐시성 데이터
- S3/MinIO: 상품 이미지와 블로그 첨부 파일 저장소

## 쿼리 구현 규칙

- 문자열 기반 JPQL/SQL `@Query`는 repository에서 사용하지 않는다.
- 단순 조회는 Spring Data JPA 파생 메서드로 유지한다.
- 동적 조건, 집계, 조인/서브쿼리가 필요한 조회는 QueryDSL repository fragment로 구현한다.

## 주요 흐름

### 인증 흐름

1. 클라이언트가 회원가입 또는 로그인 authorization 생성을 요청한다.
2. 서버가 Google authorization URL과 state를 발급한다.
3. Google callback에서 code/state를 검증한다.
4. 서버가 회원 정보를 확인하고 access/refresh token을 발급한다.
5. refresh token은 device, IP 정보와 함께 저장소에서 검증한다.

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

### 장바구니 흐름

1. 클라이언트가 `POST /api/buyers/{buyerId}/carts/{cartId}`와 `productId`로 장바구니 상품 추가를 요청한다.
2. `cartId`가 `0`이면 구매자의 활성 장바구니를 재사용하거나 새 장바구니를 생성한다.
3. 서버는 구매자와 활성 상품 존재 여부를 확인한다.
4. 동일 상품이 다른 활성 장바구니에 있고 해당 장바구니 `expiresAt`이 현재 시각 이후이면 `409 Conflict`로 거절한다.
5. 추가 또는 조회에 성공한 활성 장바구니는 `expiresAt`을 현재 시각 기준 20분 뒤로 연장한다.
6. 상품 추가 성공 시 `products.status`를 `RESERVED`로 바꿔 재고 1개 상품을 다른 사용자가 구매하지 못하게 한다.
7. 장바구니 또는 장바구니 상품 삭제 시 관련 `cart_product` 행을 삭제하고 상품 상태를 `ACTIVE`로 복구한다.
8. 만료된 장바구니는 `EXPIRED`로 바꾸고 담긴 `RESERVED` 상품을 `ACTIVE`로 복구한다.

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
