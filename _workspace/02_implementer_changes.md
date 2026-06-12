# 02 — backend-implementer 변경 내역 (회원 배송지 관리, auth 도메인)

- 날짜: 2026-06-12
- 담당: backend-implementer
- 도메인: `com.woobeee.artmarketplace.auth` (다른 도메인 신규 import 없음 — 경계 유지)
- 계획 출처: `_workspace/01_spec-author_plan.md` (S1, S3~S7)
- 컴파일 확인: 로컬에 JDK 25 미설치 → `release=25` 컴파일 불가(환경 제약). JDK 21 + `-Dmaven.compiler.release=21`로 best-effort 컴파일 통과(참조/문법 정상). `release=25` validate 게이트는 qa-verifier 담당.

## 추가 파일

| 파일 | 내용 | 단계 |
| --- | --- | --- |
| `auth/entity/OwnerType.java` | enum `{ BUYER, SELLER }` | S1 |
| `auth/repository/AddressRepository.java` | JPA 파생 메서드 3개 + 네이티브 SQL 2개 | S3 |
| `auth/api/request/AddressCreateRequest.java` | record, `@NotBlank` 검증 | S4 |
| `auth/api/request/AddressUpdateRequest.java` | record, `@NotBlank` 검증 | S4 |
| `auth/api/response/AddressResponse.java` | record + `static from(Address)` | S4 |
| `auth/service/AddressService.java` | 공개 6 메서드 + `clearCurrentDefault` 헬퍼 | S6 |
| `auth/controller/BuyerAddressController.java` | `/api/buyers/{ownerId}/addresses`, `OwnerType.BUYER` 고정 위임 | S7 |
| `auth/controller/SellerAddressController.java` | `/api/sellers/{ownerId}/addresses`, `OwnerType.SELLER` 고정 위임 | S7 |

## 수정 파일

| 파일 | 변경 | 단계 |
| --- | --- | --- |
| `auth/entity/Address.java` | `memberId UUID` 제거 → `ownerId Long`(NOT NULL), `ownerType OwnerType`(`@Enumerated(STRING)`, length 10, NOT NULL), `updatedAt LocalDateTime` 추가. 필수 컬럼 `@Column(nullable=false)` 부여(recipientName/phoneNumber/zipcode/address1/isDefault/ownerId/ownerType). Buyer/Seller 스타일로 `@Getter`/`@NoArgsConstructor(PROTECTED)`/`@Builder private` 생성자/`static create(...)`/도메인 메서드 적용. `@Table(name="address")`. | S1 |
| `auth/exception/AuthRestControllerAdvice.java` | `ResponseStatusException` 핸들러 추가(상태 그대로 매핑, `ResponseEntity<ApiResponse<LocalDateTime>>`). cart `CartRestControllerAdvice.responseStatusExceptionHandler`와 동일 패턴. 기존 400 핸들러 유지. | S5 |

## 엔티티 변경 = 스키마 변경 (schema-doc-keeper 동기화 필요)

`docs/_ddl.sql`의 `address` 테이블을 아래 매핑에 맞춰야 `SchemaValidationTest`(release=25, validate) 통과:

- `member_id UUID` 행 **제거**
- `owner_id BIGINT NOT NULL`
- `owner_type VARCHAR(10) NOT NULL`
- `updated_at TIMESTAMP(6)` (nullable)
- 기존 `recipient_name`, `phone_number`, `zipcode`, `address1` → `NOT NULL`, `is_default` → `NOT NULL`
- `name`, `address2`, `created_at`, `updated_at` → nullable
- PK `id` IDENTITY 유지

ADR-004(소유자 `(ownerId, ownerType)` 복합 모델) 작성은 schema-doc-keeper 담당.

## AddressService 메서드 시그니처

모든 메서드 첫 인자는 `(OwnerType ownerType, Long ownerId, ...)`. 패키지 `com.woobeee.artmarketplace.auth.service`.

```java
@Transactional(readOnly = true) List<AddressResponse> list(OwnerType ownerType, Long ownerId);
@Transactional(readOnly = true) AddressResponse get(OwnerType ownerType, Long ownerId, Long addressId);
@Transactional AddressResponse create(OwnerType ownerType, Long ownerId, AddressCreateRequest req);
@Transactional AddressResponse update(OwnerType ownerType, Long ownerId, Long addressId, AddressUpdateRequest req);
@Transactional void delete(OwnerType ownerType, Long ownerId, Long addressId);
@Transactional AddressResponse setDefault(OwnerType ownerType, Long ownerId, Long addressId);
// private Address findOwnedOrThrow(...) -> 없으면 ResponseStatusException(NOT_FOUND, "Address not found")
// private void clearCurrentDefault(OwnerType, Long ownerId)
```

기본배송지 불변식(트랜잭션 내):
- `create`: 회원 첫 배송지면 `isDefault=true` 강제. 이미 있고 `req.isDefault=true`면 기존 기본 해제 후 신규 기본.
- `update`: `isDefault=true`로의 전환이면 기존 기본 해제 후 본인 기본 지정.
- `setDefault`: 기존 기본 해제 후 대상 기본 지정(이미 기본이어도 멱등, 정확히 1개 보장).
- `delete`: 기본 삭제 시 `findPromotionCandidate`(가장 최근 1건) 승격, 후보 없으면 기본 없음. 비기본은 단순 삭제.
- 소유자 불일치/미존재: `findByIdAndOwnerIdAndOwnerType` empty → 404.

## AddressRepository 쿼리

- 파생: `findByIdAndOwnerIdAndOwnerType`, `existsByOwnerIdAndOwnerType`, `findByOwnerIdAndOwnerTypeAndIsDefaultTrue`
- 네이티브(`@Query nativeQuery=true`, 바인딩 파라미터만):
  - `findOwnedOrderedByDefaultAndRecent(ownerId, ownerType)` — `ORDER BY is_default DESC, COALESCE(updated_at, created_at) DESC, id DESC`
  - `findPromotionCandidate(ownerId, ownerType, excludedId)` — `WHERE ... AND id <> :excludedId ORDER BY COALESCE(updated_at, created_at) DESC, id DESC LIMIT 1`
  - 두 네이티브 메서드의 `ownerType`는 `OwnerType.name()`(문자열)로 바인딩(컬럼이 `VARCHAR`). 단일 소유자 범위 단일 쿼리 → N+1 없음.

## 신규 엔드포인트 (각 컨트롤러 동일, 경로 prefix만 상이)

`{base}` = `/api/buyers/{ownerId}/addresses` (BUYER) | `/api/sellers/{ownerId}/addresses` (SELLER)

| 기능 | 매핑 | 응답 |
| --- | --- | --- |
| 목록 | `GET {base}` | `ApiResponse.success(List<AddressResponse>)` |
| 단건 | `GET {base}/{addressId}` | `ApiResponse.success(AddressResponse)` |
| 생성 | `POST {base}` (`@ResponseStatus(CREATED)`, `@Valid`) | `ApiResponse.createSuccess(AddressResponse)` |
| 수정 | `PUT {base}/{addressId}` (`@Valid`) | `ApiResponse.success(AddressResponse)` |
| 삭제 | `DELETE {base}/{addressId}` | `ApiResponse.deleteSuccess(null, "Address deleted")` |
| 기본지정 | `PATCH {base}/{addressId}/default` | `ApiResponse.success(AddressResponse)` |

## 발행/소비 이벤트

- 없음. 도메인 경계 교차 추가 없음(auth 내부 완결). 주문/결제(C)에서의 기본배송지 소비는 범위 외.

## ADDR-AC 충족 매핑

| AC | 충족 위치 |
| --- | --- |
| ADDR-AC-01 | `AddressService.create` 첫 배송지 자동 기본 (`existsByOwnerIdAndOwnerType` false → `makeDefault=true`) |
| ADDR-AC-02 | `AddressService.create` 비기본 저장 (`req.isDefault=false` & 기존 존재) |
| ADDR-AC-03 | `AddressService.create` + `clearCurrentDefault` (새 기본 지정 시 기존 해제) |
| ADDR-AC-04 | `AddressCreateRequest`/`AddressUpdateRequest` `@NotBlank` + `MethodArgumentNotValidException` advice(400) |
| ADDR-AC-05 | `AddressService.setDefault` (기존 해제 후 지정) |
| ADDR-AC-06 | `AddressService.setDefault` 멱등(이미 기본이어도 정확히 1개) |
| ADDR-AC-07 | `AddressService.delete` + `findPromotionCandidate` 승격 |
| ADDR-AC-08 | `AddressService.delete` 승격 후보 없음 → 기본 없음 |
| ADDR-AC-09 | `AddressService.delete` 비기본 단순 삭제 |
| ADDR-AC-10 | `AddressRepository.findOwnedOrderedByDefaultAndRecent` (기본 우선·최신순) |
| ADDR-AC-11 | `findOwnedOrThrow` empty → 404 + advice `ResponseStatusException` 핸들러 |
| ADDR-AC-12 | 동일(미존재 → 404) |
| ADDR-AC-13 | `findByIdAndOwnerIdAndOwnerType` / 네이티브 쿼리의 `ownerType` 필터(소유자 격리) |
| ADDR-AC-14 | `Address.update`/`markDefault`/`clearDefault`의 `updatedAt` 갱신 |
| ADDR-AC-15 | Buyer/Seller 컨트롤러 `OWNER_TYPE` 고정 위임 |

## 후속 담당자 메모

- schema-doc-keeper: 위 "엔티티 변경 = 스키마 변경" 항목으로 `docs/_ddl.sql` `address` 갱신 + `ADR-004-address.md` 작성. `SchemaValidationTest`(release=25, validate) 통과 보장.
- test-author: `AddressServiceTest` + `AddressControllerTest`에 ADDR-AC ID 주석 참조. `deleteSuccess`는 2-arg(`data, message`) 시그니처만 존재 — 삭제 응답 data는 null.
- qa-verifier: 전체 게이트(`./mvnw test ...validate`, `cd front && npm run build`). 로컬 JDK 25 부재로 implementer 측은 release=21 best-effort 컴파일까지만 확인함.
