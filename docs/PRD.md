# PRD

`art-market-place`는 예술 작품과 콘텐츠를 중심으로 회원, 상품, 그리고 기술 블로그 기능을 제공하는 웹 서비스다.

## 목표

- 구매자와 판매자가 Google OAuth 기반 흐름으로 가입/로그인할 수 있다.
- 판매자는 상품 정보를 등록하고 이미지를 S3 호환 스토리지에 업로드할 수 있다.
- 사용자는 블로그 게시글을 조회하고, 댓글과 좋아요로 상호작용할 수 있다.
- 구매자는 상품을 장바구니에 담고, 장바구니 상품은 20분 동안 임시 선점된다.
- 프론트엔드는 게시글 목록/상세, 로그인/회원가입, 기본 사용자 메뉴를 제공한다.

## 사용자

- 비회원: 게시글과 일부 공개 콘텐츠를 조회한다.
- 구매자: 로그인 후 콘텐츠 상호작용과 구매자 기능을 이용한다.
- 판매자: 로그인 후 상품 등록과 판매자 기능을 이용한다.
- 운영/개발자: 문서와 Harness 계획을 기준으로 변경을 검증한다.

## 핵심 기능

### 인증/회원

- 구매자 회원가입 authorization 시작: `POST /api/auth/signup/buyers`
- 판매자 회원가입 authorization 시작: `POST /api/auth/signup/sellers`
- 로그인 authorization 시작: `POST /api/auth/login`
- Google callback 처리: `POST /api/auth/callback-google`
- 토큰 발급: `POST /api/auth/access-tokens`
- 토큰 재발급: `POST /api/auth/refresh-tokens`

### 상품

- 상품 목록 조회: `GET /api/products`
  - `q`: 상품명, 상품설명, 상품 치수/형태/재료, 판매자 nickname, 태그명 기준 통합 검색어
  - `artist`: 판매자 nickname 필터
  - `tag`: 태그명 필터
  - 응답은 이미지 object key와 브라우저 표시용 presigned image URL을 함께 포함한다.
- 상품 이미지 Presigned URL 발급: `POST /api/products/images`
- 상품 등록: `POST /api/products`
  - 필수 입력: 상품명, 상품설명, 치수, 형태, 재료, 가격, 대표 이미지
- 상품 이미지 수동 복구: `POST /api/products/{productId}/images`

### 장바구니

- 장바구니 조회: `GET /api/buyers/{buyerId}/carts/{cartId}`
  - 활성 장바구니를 조회하면 장바구니 만료 시간이 현재 시각 기준 20분 뒤로 연장된다.
- 장바구니 상품 추가: `POST /api/buyers/{buyerId}/carts/{cartId}`
  - 요청 본문은 `productId`를 포함한다.
  - `cartId`가 `0`이면 구매자의 활성 장바구니를 재사용하거나 새 장바구니를 생성한다.
  - 추가 성공 시 상품 상태를 `RESERVED`로 바꿔 20분 동안 다른 사용자가 구매할 수 없게 한다.
  - 상품이 다른 활성 장바구니에서 20분 예약 상태이면 `409 Conflict`로 거절한다.
- 장바구니 삭제: `DELETE /api/buyers/{buyerId}/carts/{cartId}`
  - 장바구니를 삭제 상태로 바꾸고 담긴 상품을 다시 `ACTIVE`로 복구한다.
- 장바구니 상품 삭제: `DELETE /api/buyers/{buyerId}/carts/{cartId}/products/{productId}`
  - 해당 상품을 장바구니에서 제거하고 상품을 다시 `ACTIVE`로 복구한다.

### 블로그

- 게시글 목록 조회: `GET /api/back/posts`
- 게시글 상세 조회: `GET /api/back/posts/{postId}`
- 게시글 저장/삭제: `POST`, `DELETE /api/back/posts`
- 카테고리 조회/생성/삭제: `/api/back/categories`
- 댓글 조회/생성/삭제: `/api/back/comments`
- 좋아요 등록/취소: `/api/back/likes`

## 비기능 요구사항

- DB 스키마는 Hibernate validate로 검증한다.
- 이미지 업로드는 서버 직접 업로드보다 Presigned URL 기반 직접 업로드를 우선한다.
- 장바구니 상품 예약은 상품 상태(`products.status=RESERVED`)와 활성 장바구니 만료 시각(`cart.expires_at`) 기준으로 판단한다.
- 토큰과 OAuth state는 Redis 기반 저장소를 사용한다.
- API 응답은 도메인별 `ApiResponse` 형식을 유지한다.
- 변경 사항은 Maven 테스트와 프론트 빌드로 검증한다.

## 현재 제약

- 로컬 검증은 PostgreSQL, Redis, MinIO 등 외부 서비스 상태에 의존할 수 있다.
- 프론트 빌드는 `next/font`가 Google Fonts를 조회하므로 네트워크 상태에 영향을 받는다.
- 일부 테스트는 컨텍스트 구성 미비나 외부 인프라 부재로 실패할 수 있으며, 이 경우 원인을 문서화하고 수정한다.
