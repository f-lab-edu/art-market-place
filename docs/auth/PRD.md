# PRD — auth (인증/회원)

`auth` 도메인은 구매자/판매자 회원, Google OAuth 기반 로그인, access/refresh token 발급·재발급을 담당한다.

- 베이스 경로: `/api/auth`
- 코드: `com.woobeee.artmarketplace.auth`
- 전역 맥락: [`../_global/PRD.md`](../_global/PRD.md)

## 목표

- 구매자(Buyer)와 판매자(Seller)가 Google OAuth로 가입·로그인한다.
- 로그인 후 access/refresh token으로 인증 상태를 유지하고, refresh로 재발급한다.
- 토큰은 발급 시점의 디바이스/IP 정보와 함께 관리한다.

## 회원 모델

- `Buyer`, `Seller` 엔티티와 공통 `Address`, 회원 구분 `MemberType`.
- 활성 상태 여부(`isActive`)로 가입 완료/이용 가능 회원을 구분한다.
- 저장소: `BuyerRepository`, `SellerRepository` (Spring Data JPA).

## 핵심 기능 (엔드포인트)

| 기능 | 메서드 · 경로 |
| --- | --- |
| 구매자 회원가입 authorization 시작 | `POST /api/auth/signup/buyers` |
| 판매자 회원가입 authorization 시작 | `POST /api/auth/signup/sellers` |
| 로그인 authorization 시작 | `POST /api/auth/login` |
| Google callback 처리 | `POST /api/auth/callback-google` |
| access token 발급 | `POST /api/auth/access-tokens` |
| refresh token 재발급 | `POST /api/auth/refresh-tokens` |

## 인증 흐름

1. 클라이언트가 회원가입 또는 로그인 authorization 생성을 요청한다.
2. 서버가 Google authorization URL과 state를 발급한다. state는 Redis에 TTL(기본 600초)과 함께 저장된다(`RedisGoogleAuthorizationStateStore`).
3. Google callback에서 code/state를 검증한다(`GoogleOauthClient`, `GoogleIdentityVerifier`).
4. 회원 정보를 확인/생성하고 access/refresh token을 발급한다(`TokenService`).
5. 토큰은 `TokenMetadata`(memberId, role, device, ip)와 함께 Redis(`RedisTokenStore`)에 저장된다.

## 토큰 정책

- access/refresh token은 UUID 기반(`UuidTokenGenerator`)으로 생성한다.
- 타입별 TTL은 `AuthTokenType`이 정의한다.
- **refresh 재발급 시 디바이스 일치를 검증**한다. role 없음/디바이스 불일치/만료는 `401 Unauthorized`로 거절한다. IP 불일치는 현재 경고 후속 처리(TODO)로 두고 거절하지 않는다. 상세: [`adr/ADR-001-authdevice.md`](adr/ADR-001-authdevice.md).
- 재발급에 성공하면 사용한 refresh token은 즉시 삭제(rotation)한다.

## 인수 기준 (Acceptance Criteria)

각 항목은 테스트로 커버한다(프로세스 규칙은 `CLAUDE.md`). 동작/계약 변경 시 이 표를 먼저 갱신하고 테스트를 함께 수정한다.

| ID | 인수 기준 (Given–When–Then) | 커버 테스트 |
| --- | --- | --- |
| AUTH-AC-01 | 토큰 발급 시 access는 15분, refresh는 30일 TTL로 저장한다 | `TokenServiceTest` |
| AUTH-AC-02 | 유효하지 않거나 만료(잔여 TTL ≤ 0)된 refresh token으로 재발급하면 `401`을 반환한다 | `TokenServiceTest` |
| AUTH-AC-03 | 저장된 `role`이 비어 있으면 재발급은 `401`을 반환한다 | `TokenServiceTest` |
| AUTH-AC-04 | 요청 `device`가 저장된 `device`와 다르면 재발급은 `401`을 반환한다 | `TokenServiceTest` |
| AUTH-AC-05 | 재발급에 성공하면 새 access/refresh를 발급하고 사용한 refresh token을 삭제(rotation)한다 | `TokenServiceTest` |
| AUTH-AC-06 | `ip`가 달라도 device가 일치하면 재발급은 거절하지 않고 진행한다(현재 정책, IP 경고는 TODO) | `TokenServiceTest` |
| AUTH-AC-07 | Google callback에서 state/code 검증에 실패하면 인증을 거절한다 | `AuthServiceTest` |
| AUTH-AC-08 | 구매자/판매자 회원가입이 성공하면 해당 엔티티를 `active=true`로 생성한다 | `AuthServiceTest` |

## 회원 배송지 관리 (Member Address)

모든 회원(buyer/seller)이 자신의 배송지를 관리한다. 소유자는 `(ownerId Long, ownerType BUYER|SELLER)` 복합으로 식별하며, 역할별 경로를 통해 접근한다. 설계: [`../superpowers/specs/2026-06-12-member-address-design.md`](../superpowers/specs/2026-06-12-member-address-design.md), 소유자 모델 결정: [`adr/ADR-004-address.md`](adr/ADR-004-address.md).

### 엔드포인트

`{role}` ∈ {`buyers`,`sellers`}, `{ownerId}` = 로그인 회원 PK.

| 기능 | 메서드 · 경로 |
| --- | --- |
| 배송지 목록 조회 | `GET /api/{role}/{ownerId}/addresses` (기본배송지 우선, 최신순) |
| 배송지 단건 조회 | `GET /api/{role}/{ownerId}/addresses/{addressId}` |
| 배송지 생성 | `POST /api/{role}/{ownerId}/addresses` |
| 배송지 수정 | `PUT /api/{role}/{ownerId}/addresses/{addressId}` |
| 배송지 삭제 | `DELETE /api/{role}/{ownerId}/addresses/{addressId}` |
| 기본배송지 지정 | `PATCH /api/{role}/{ownerId}/addresses/{addressId}/default` |

`BuyerAddressController`/`SellerAddressController`는 경로(`ownerType`)만 다른 얇은 래퍼로, 공통 `AddressService`에 위임한다.

### 기본배송지 규칙

- 회원당 기본배송지는 정확히 1개다.
- 첫 배송지는 자동으로 기본배송지가 된다.
- 새 기본배송지를 지정하면 기존 기본배송지는 동일 트랜잭션에서 해제된다.
- 기본배송지를 삭제하면 남은 배송지 중 가장 최근 것이 기본으로 승격된다(남은 게 없으면 기본 없음).

### 필수 필드

- 필수: `recipientName`, `phoneNumber`, `zipcode`, `address1`.
- 선택: `name`(별칭), `address2`(상세주소).

## 인수 기준 — 배송지 (Acceptance Criteria)

| ID | 인수 기준 (Given–When–Then) | 커버 테스트 |
| --- | --- | --- |
| ADDR-AC-01 | 회원이 첫 배송지를 생성하면 `isDefault=true`인 기본배송지로 저장한다 | `AddressServiceTest` |
| ADDR-AC-02 | 이미 배송지가 있는 회원이 새 배송지를 `isDefault=false`로 생성하면 기존 기본배송지는 유지하고 새 배송지는 비기본으로 저장한다 | `AddressServiceTest` |
| ADDR-AC-03 | 이미 기본배송지가 있는 회원이 새 배송지를 `isDefault=true`로 생성하면 기존 기본배송지를 해제하고 새 배송지를 기본으로 저장한다(회원당 기본 정확히 1개) | `AddressServiceTest` |
| ADDR-AC-04 | `recipientName`/`phoneNumber`/`zipcode`/`address1` 중 하나라도 비어 있으면 생성/수정은 `400`을 반환한다 | `AddressControllerTest` |
| ADDR-AC-05 | 비기본 배송지에 기본 지정(`PATCH .../default`)을 하면 그 배송지를 기본으로 만들고 기존 기본배송지를 해제한다 | `AddressServiceTest` |
| ADDR-AC-06 | 이미 기본인 배송지에 기본 지정을 해도 결과적으로 회원당 기본은 정확히 1개로 유지된다(멱등) | `AddressServiceTest` |
| ADDR-AC-07 | 기본배송지를 삭제하면 남은 배송지 중 가장 최근(생성/수정 기준) 것을 기본으로 승격한다 | `AddressServiceTest` |
| ADDR-AC-08 | 마지막 남은(유일한) 기본배송지를 삭제하면 회원에게 기본배송지가 없는 상태가 된다 | `AddressServiceTest` |
| ADDR-AC-09 | 비기본 배송지를 삭제하면 기존 기본배송지는 그대로 유지된다 | `AddressServiceTest` |
| ADDR-AC-10 | 배송지 목록 조회는 기본배송지를 가장 앞에 두고 그 외에는 최신순으로 정렬해 반환한다 | `AddressServiceTest` |
| ADDR-AC-11 | 다른 회원 소유의 `addressId`를 조회/수정/삭제/기본지정하면 `404`를 반환한다(소유자 불일치) | `AddressServiceTest` |
| ADDR-AC-12 | 존재하지 않는 `addressId`를 조회/수정/삭제/기본지정하면 `404`를 반환한다 | `AddressServiceTest` |
| ADDR-AC-13 | `sellers` 경로로 생성한 배송지는 `buyers` 경로(동일 `ownerId`)에서 조회되지 않는다(`ownerType`로 소유자 격리) | `AddressServiceTest` |
| ADDR-AC-14 | 배송지를 수정하면 변경 필드를 반영하고 `updatedAt`을 갱신한다 | `AddressServiceTest` |
| ADDR-AC-15 | 같은 `ownerId`라도 `buyers`/`sellers` 경로는 각각 `AddressService`에 `ownerType=BUYER`/`SELLER`로 위임해 동일 로직을 수행한다 | `AddressControllerTest` |

## 설정

- `oauth.google.*` (`application.yaml`): client-id/secret, redirect-uri, authorization-uri, token-uri, scope, state TTL, 타임아웃. (`GoogleOauthProperties`)
- 시크릿은 환경변수(`GOOGLE_CLIENT_SECRET`, `GOOGLE_REDIRECT_URI`)로 주입한다.

## 비기능 요구사항

- 토큰·OAuth state는 Redis 저장소를 사용한다([`../_global/adr/ADR-002-redis.md`](../_global/adr/ADR-002-redis.md)).
- 인증 실패는 도메인 advice(`AuthRestControllerAdvice`)로 일관된 응답을 반환한다.
- access token 기반 loginId는 `_common`의 `AccessTokenLoginIdHeaderFilter`가 헤더로 주입한다.
