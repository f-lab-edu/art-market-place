# 회원 배송지 관리 (Member Address) — 설계

- 날짜: 2026-06-12
- 서브프로젝트: **B. 회원 배송지 관리** (전체 요청의 2/3; A 상품 상세는 완료, C 주문/결제는 후속)
- 도메인: **`auth`** (`Address` 엔티티가 이미 `auth/entity`에 존재) — 백엔드 신규 + 프론트 신규

## 배경 / 결정 사항 (사용자 확인)

- 대상: **모든 회원(buyer + seller)**.
- 라우팅/식별: **역할별 경로** `/api/buyers/{ownerId}/addresses`, `/api/sellers/{ownerId}/addresses`
  (토큰 필터 변경 없이 기존 cart 경로 패턴과 일치). 소유자는 `(ownerId Long, ownerType BUYER|SELLER)` 복합.
- 도로명주소: **행정안전부 도로명주소 JS 팝업(juso.go.kr)** — 프론트 전용 연동, 백엔드는 결과만 저장.

## 1. 스키마 변경

기존 `Address`는 스캐폴딩만 된 상태로 `member_id UUID`를 쓰나 실제 회원 PK는 `Long`이다. 소유자를 복합 키로 교정한다.

| 항목 | 변경 |
| --- | --- |
| `Address.memberId UUID` | → `ownerId Long` + `ownerType` enum(`BUYER`/`SELLER`) |
| 추가 | `updatedAt LocalDateTime` |
| `_ddl.sql` `address` | `member_id UUID` 제거 → `owner_id BIGINT NOT NULL`, `owner_type VARCHAR(10) NOT NULL`, `updated_at TIMESTAMP(6)` |
| 검증 | `SchemaValidationTest`(JPA ↔ PostgreSQL) 통과 |

필드 의미: `name`=배송지 별칭, `recipientName`=수령인, `phoneNumber`, `zipcode`, `address1`=도로명 주소, `address2`=상세주소, `isDefault`.

## 2. API (역할별 경로, `auth` 도메인)

`{role}` ∈ {`buyers`,`sellers`}, `{ownerId}` = 로그인 회원 PK.

| 기능 | 메서드 · 경로 |
| --- | --- |
| 목록 조회 | `GET /api/{role}/{ownerId}/addresses` (기본배송지 우선, 최신순) |
| 단건 조회 | `GET /api/{role}/{ownerId}/addresses/{addressId}` |
| 생성 | `POST /api/{role}/{ownerId}/addresses` |
| 수정 | `PUT /api/{role}/{ownerId}/addresses/{addressId}` |
| 삭제 | `DELETE /api/{role}/{ownerId}/addresses/{addressId}` |
| 기본배송지 지정 | `PATCH /api/{role}/{ownerId}/addresses/{addressId}/default` |

`BuyerAddressController` / `SellerAddressController` 두 얇은 래퍼가 공통 `AddressService(ownerType, ownerId, ...)`에 위임한다(경로만 다르고 로직 동일). 단순 조회는 JPA 파생 메서드, 정렬된 목록은 네이티브 SQL(N+1 없이).

## 3. 기본배송지 규칙

- 회원당 기본배송지 **정확히 1개**.
- 첫 배송지는 자동으로 기본.
- 새 기본 지정 시 기존 기본 해제(동일 트랜잭션).
- 기본배송지 삭제 시 남은 것 중 **가장 최근 것**을 기본으로 승격(남은 게 없으면 기본 없음).

## 4. 검증 / 예외

- 필수: `recipientName`, `phoneNumber`, `zipcode`, `address1`. (`name`/`address2` 선택)
- 다른 회원의 `addressId` 접근 → `404`(소유자 불일치). 미존재 → `404`.
- 예외는 `auth` 도메인 advice 패턴으로 일관 처리.

## 5. 프론트엔드

- 신규 `/mypage/addresses`: 배송지 목록(기본 배지) + 추가/수정 폼 + 삭제(확인 다이얼로그) + 기본 지정.
- `useAuth()`의 `memberId`+`role`(`isSeller`)로 `buyers`/`sellers` 경로 분기.
- 행안부 도로명주소 JS 팝업: `juso.go.kr` 스크립트 로드 → 주소 선택 → 콜백으로 `zipcode`/도로명(`address1`) 자동 채움, `address2`만 직접 입력. 승인키 `NEXT_PUBLIC_JUSO_CONFIRM_KEY`(개발용 테스트키).
- `lib/api.ts`에 `addressAPI`, `lib/types.ts`에 `Address`/요청·응답 타입 추가.

## 6. 문서 / AC

- `docs/auth/PRD.md`에 배송지 기능 + `ADDR-AC-01..n` 인수기준 표 추가(테스트 단일 출처).
- 소유자 모델 결정 → `docs/auth/adr/ADR-004-address.md`.
- `docs/front/PRD.md`에 `/mypage/addresses` 추가.

## 범위 외 (후속)

- 주문 시 기본배송지를 가져다 쓰는 연결 → C(주문/결제).
- 행안부 API 백엔드 프록시 → 안 함(프론트 팝업 방식).

## 검증

```bash
./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate
cd front && npm run build
```
