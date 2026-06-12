# ADR-004. 배송지 소유자는 (ownerId Long, ownerType BUYER|SELLER) 복합으로 식별한다

- 상태: 적용
- 범위: auth

## 맥락

`Address`는 스캐폴딩 단계에서 소유자를 `member_id UUID`로 들고 있었으나, 실제 회원 PK는
`Buyer`/`Seller` 모두 `BIGINT IDENTITY`(`Long`)다(ADR-003에서 회원을 두 엔티티로 분리). 즉 기존 매핑은
실제 회원 식별 방식과 타입(UUID ≠ Long)·구조(단일 키 ≠ (도메인, id) 조합) 모두에서 어긋났다.

배송지는 구매자·판매자 **모두**가 사용한다. ADR-003에 따라 `memberId`는 도메인(buyer/seller) 내에서만
유일하므로 회원을 가리킬 때 항상 역할/타입을 함께 다뤄야 한다. 따라서 `Address`가 회원을 어떻게 참조하고,
API가 회원을 어떻게 식별·격리할지 결정해야 한다.

## 결정

배송지 소유자를 **`(ownerId Long, ownerType OwnerType)` 복합**으로 식별한다.

- `Address.memberId UUID` 제거 → `ownerId Long`(`owner_id BIGINT NOT NULL`) +
  `ownerType OwnerType`(`@Enumerated(STRING)`, `owner_type VARCHAR(10) NOT NULL`).
- `OwnerType` enum = `{ BUYER, SELLER }` (auth 도메인 신규). ADR-003의 `MemberType` 역할 구분과 정렬되며,
  배송지 소유자 격리에 특화한 별도 타입으로 둔다.
- `updatedAt LocalDateTime`(`updated_at TIMESTAMP(6)`, nullable) 추가 — 수정/기본 토글 시각을 기록하고
  목록 정렬(최신순)의 기준으로 쓴다.
- 모든 소유자 범위 조회·검증은 `(ownerId, ownerType)`를 함께 조건으로 건다
  (`findByIdAndOwnerIdAndOwnerType`, 네이티브 정렬/승격 쿼리의 `WHERE owner_id=:ownerId AND owner_type=:ownerType`).

### 역할별 경로 선택

API는 **역할별 경로** `/api/buyers/{ownerId}/addresses`, `/api/sellers/{ownerId}/addresses`로 나눈다.

- `BuyerAddressController`/`SellerAddressController`가 각각 `OwnerType.BUYER`/`SELLER`를 고정해
  공통 `AddressService(ownerType, ownerId, ...)`에 위임한다. 경로(prefix)만 다르고 로직은 동일하다.
- 기존 cart 경로(`/api/buyers/{buyerId}/...`) 패턴과 일치해 토큰 필터(`AccessTokenLoginIdHeaderFilter`)
  변경 없이 역할이 경로에 명시된다. `ownerType`을 경로가 결정하므로 요청 본문/쿼리로 역할을 위조할 수 없다.

### 기본배송지 규칙

회원당 기본배송지는 **정확히 1개**라는 불변식을 `AddressService`가 동일 트랜잭션 내에서 유지한다.

- 첫 배송지는 자동으로 기본(`existsByOwnerIdAndOwnerType` false → `isDefault=true` 강제).
- 새 기본 지정(생성 시 `isDefault=true` / `PATCH .../default`)은 기존 기본을 먼저 해제한 뒤 대상에 지정한다.
- 이미 기본인 대상에 기본 지정해도 결과는 정확히 1개로 유지된다(멱등).
- 기본 삭제 시 남은 배송지 중 **가장 최근**(`COALESCE(updated_at, created_at)` 기준) 1건을 기본으로 승격하고,
  남은 게 없으면 기본 없음이 된다.

## 근거

- 실제 회원 모델(ADR-003: Long PK, role 분리)과 1:1로 맞아 `SchemaValidationTest`(JPA ↔ PostgreSQL)가 통과한다.
  UUID 스캐폴딩은 어떤 실제 회원과도 조인/매칭되지 않아 사용 불가였다.
- `(ownerId, ownerType)`를 모든 쿼리 조건으로 강제해 소유자 격리(다른 회원·다른 역할의 배송지 비노출)를
  데이터 접근 계층에서 보장한다(ADDR-AC-11/12/13).
- 역할별 경로는 cart와 동일 관례라 학습 비용이 낮고, 인증 헤더 전파(ADR-001-authheader) 구조를 건드리지 않는다.

## 트레이드오프 / 한계

- 소유자가 단일 외래키가 아닌 복합(`owner_id` + `owner_type`)이라 DB FK 제약을 걸 수 없다(애플리케이션이 무결성 책임).
- buyer/seller 컨트롤러 두 개를 유지해야 한다(로직은 공유하나 매핑 클래스가 둘).
- `OwnerType`과 `MemberType`이 의미상 겹친다. 현재는 배송지 격리에 한정해 별도로 두며, 통합 여부는 향후 과제로 남긴다.

## 향후 과제

- 주문/결제(C)에서 기본배송지를 가져다 쓰는 연결 — 본 ADR 범위 외. 소비 시 `(ownerId, ownerType)` 식별을 그대로 재사용.
- `OwnerType` ↔ `MemberType` 통합 또는 공통 추상화 검토.
- 회원당 기본 1개 불변식을 DB 부분 유니크 인덱스(`WHERE is_default`)로 이중 방어할지 검토(현재는 서비스 트랜잭션으로만 보장).

## 대안 (기각)

- **`member_id UUID` 유지**: 실제 회원 PK(Long)와 타입 불일치로 매핑 검증 실패, 어떤 회원과도 연결 불가.
- **단일 `member_id BIGINT`(역할 컬럼 없음)**: buyer/seller PK 공간이 겹쳐(둘 다 1부터 IDENTITY) 소유자 격리가 깨진다.
- **단일 통합 경로 + 본문/토큰으로 역할 판별**: 역할 위조 표면이 생기고 cart 경로 관례와 어긋난다.
