# 01 — 회원 배송지 관리 (Member Address) 구현 계획

- 날짜: 2026-06-12
- 도메인: `auth` (`com.woobeee.artmarketplace.auth`)
- 설계 출처: `_workspace/00_design.md` = `docs/superpowers/specs/2026-06-12-member-address-design.md`
- AC 출처: `docs/auth/PRD.md` → `## 인수 기준 — 배송지 (Acceptance Criteria)` (`ADDR-AC-01 .. ADDR-AC-15`)

## 0. 도메인 경계 / 원칙

- 전부 `auth` 도메인 내부에서 완결한다. `product`/`cart`/`blog`로의 신규 의존을 만들지 않는다(주문에서 기본배송지를 가져다 쓰는 연결은 범위 외 — C 후속).
- 정렬·소유자 필터가 들어가는 목록 조회는 **네이티브 SQL**로 작성한다(루프 내 단건 조회 금지, N+1 없이 한 번에). 단순 단건/존재 확인은 JPA 파생 메서드.
- 엔티티 변경 = 스키마 변경. **나는 코드/스키마를 직접 구현하지 않는다.** 본 계획·AC만 산출하고, 엔티티/서비스/컨트롤러는 `backend-implementer`, `_ddl.sql`·문서·ADR은 `schema-doc-keeper`, 테스트는 `test-author`가 처리한다.

## 1. 스키마 변경 항목 (schema-doc-keeper 담당)

기존 `Address`는 스캐폴딩 상태로 `member_id UUID`를 쓰나 실제 회원 PK는 `Long`이다. 소유자를 복합 키로 교정한다. **`schema-doc-keeper`가 `docs/_ddl.sql`과 ADR을 코드에 맞춘다.**

| 항목 | 변경 | 충족 AC |
| --- | --- | --- |
| 엔티티 `Address.memberId UUID` 제거 | → `ownerId Long`(`owner_id BIGINT NOT NULL`) + `ownerType OwnerType`(`owner_type VARCHAR(10) NOT NULL`) | ADDR-AC-11~13 |
| 엔티티 `Address.updatedAt LocalDateTime` 추가 | `updated_at TIMESTAMP(6)` | ADDR-AC-14 |
| `docs/_ddl.sql` `address` 테이블 | `member_id UUID` 행 제거 → `owner_id BIGINT NOT NULL`, `owner_type VARCHAR(10) NOT NULL`, `updated_at TIMESTAMP(6)` 추가 | — |
| `docs/auth/adr/ADR-004-address.md` 신규 | 소유자 `(ownerId, ownerType)` 복합 모델 결정 기록 | — |
| `SchemaValidationTest` | JPA 매핑 ↔ PostgreSQL 스키마 검증 통과(`ddl-auto=validate`) | — |

> 검증 명령: `./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate`

## 2. 엔티티 (backend-implementer)

### 2.1 `auth/entity/OwnerType.java` (신규 enum)

```
public enum OwnerType { BUYER, SELLER }
```

### 2.2 `auth/entity/Address.java` (수정)

- 필드: `Long id`(IDENTITY), `String name`(별칭, nullable), `String recipientName`, `String phoneNumber`, `String zipcode`, `String address1`, `String address2`(nullable), `boolean isDefault`, `LocalDateTime createdAt`, `LocalDateTime updatedAt`, `Long ownerId`(NOT NULL), `@Enumerated(EnumType.STRING) OwnerType ownerType`(NOT NULL, length 10).
- `memberId UUID` 제거.
- Buyer/Seller 엔티티 패턴과 일관: `@Getter`, `@NoArgsConstructor(PROTECTED)`, `@Builder private` 생성자, 정적 팩토리 `create(...)`.
- 도메인 행위 메서드(서비스가 트랜잭션 내 호출):
  - `static Address create(OwnerType, Long ownerId, fields..., boolean isDefault)` → `createdAt/updatedAt=now()`.
  - `void update(fields...)` → 필드 갱신 + `updatedAt=now()`. (ADDR-AC-14)
  - `void markDefault()` / `void clearDefault()` → `isDefault` 토글 + `updatedAt=now()`. (ADDR-AC-03/05/06/07)

## 3. Repository (backend-implementer)

`auth/repository/AddressRepository.java` (`extends JpaRepository<Address, Long>`)

| 메서드 | 종류 | 목적 | 충족 AC |
| --- | --- | --- | --- |
| `Optional<Address> findByIdAndOwnerIdAndOwnerType(Long id, Long ownerId, OwnerType ownerType)` | JPA 파생 | 소유자 일치 단건 조회. `empty` → 서비스가 404. | ADDR-AC-11/12/13 |
| `boolean existsByOwnerIdAndOwnerType(Long ownerId, OwnerType ownerType)` | JPA 파생 | 첫 배송지 여부 판정(자동 기본). | ADDR-AC-01 |
| `Optional<Address> findByOwnerIdAndOwnerTypeAndIsDefaultTrue(Long ownerId, OwnerType ownerType)` | JPA 파생 | 현재 기본배송지 1건 해제용. | ADDR-AC-03/05 |
| 목록 조회 (네이티브 SQL) | `@Query(nativeQuery=true)` | 소유자 필터 + **기본 우선, 최신순** 정렬. `ORDER BY is_default DESC, COALESCE(updated_at, created_at) DESC, id DESC`. 바인딩 파라미터만 사용. | ADDR-AC-10 |
| 승격 후보 조회 (네이티브 SQL) | `@Query(nativeQuery=true)` | 기본 삭제 시 "가장 최근" 1건. `WHERE owner_id=:ownerId AND owner_type=:ownerType AND id<>:excludedId ORDER BY COALESCE(updated_at, created_at) DESC, id DESC LIMIT 1`. | ADDR-AC-07/08 |

> 네이티브 SQL 메서드의 `ownerType`는 enum의 `name()`(문자열)로 바인딩한다(`owner_type`이 `VARCHAR`). 단일 소유자 범위 조회라 N+1 없음(루프 단건 조회 없이 한 쿼리).

## 4. DTO (backend-implementer)

요청은 `jakarta.validation` 필수 필드 검증(`@NotBlank`)으로 ADDR-AC-04를 컨트롤러 단에서 충족한다.

### `auth/api/request/AddressCreateRequest.java`
- `@NotBlank recipientName`, `@NotBlank phoneNumber`, `@NotBlank zipcode`, `@NotBlank address1`
- `name`(선택), `address2`(선택), `boolean isDefault`(기본 false)

### `auth/api/request/AddressUpdateRequest.java`
- 생성과 동일 필드 + 검증. (`isDefault`는 수정 본문에 포함하되, 기본 전환은 PATCH 경로를 1차 출처로 둔다 — 구현은 update 시 `isDefault=true`면 ADDR-AC-03 규칙 동일 적용)

### `auth/api/response/AddressResponse.java` (record)
- `id, name, recipientName, phoneNumber, zipcode, address1, address2, isDefault, createdAt, updatedAt`
- `static AddressResponse from(Address)`

## 5. 예외 타입 (backend-implementer)

- 소유자 불일치/미존재 → `org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "Address not found")`. cart 도메인과 동일하게 상태를 던지는 방식으로 통일.
- **`auth/exception/AuthRestControllerAdvice`에 `ResponseStatusException` 핸들러 추가 필요.** 현재 advice는 `MethodArgumentNotValidException`(400)만 처리한다. `CartRestControllerAdvice`의 `responseStatusExceptionHandler`(상태 그대로 매핑)와 동일 패턴을 복제해 404가 정상 응답되게 한다. (ADDR-AC-11/12 충족의 전제)
- 필수 필드 누락(400)은 기존 `MethodArgumentNotValidException` 핸들러가 처리(ADDR-AC-04).

## 6. AddressService (backend-implementer)

`auth/service/AddressService.java` — `@Service @RequiredArgsConstructor`, 상태 변경 메서드는 `@Transactional`. 두 컨트롤러가 공유하는 단일 진입점. 모든 메서드 첫 인자는 `(OwnerType ownerType, Long ownerId, ...)`.

| 시그니처 | 책임 | 충족 AC |
| --- | --- | --- |
| `List<AddressResponse> list(OwnerType ownerType, Long ownerId)` | 네이티브 정렬 쿼리로 기본 우선·최신순 목록 반환. | ADDR-AC-10, AC-13 |
| `AddressResponse get(OwnerType ownerType, Long ownerId, Long addressId)` | `findByIdAndOwnerIdAndOwnerType`; 없으면 404. | ADDR-AC-11/12/13 |
| `AddressResponse create(OwnerType, Long ownerId, AddressCreateRequest req)` | 회원에게 배송지가 없으면 `isDefault=true` 강제(첫 배송지 자동 기본). 있고 `req.isDefault=true`면 기존 기본 해제 후 신규 기본. 있고 false면 비기본 저장. | ADDR-AC-01/02/03 |
| `AddressResponse update(OwnerType, Long ownerId, Long addressId, AddressUpdateRequest req)` | 소유 검증(404) 후 필드 갱신·`updatedAt` 갱신. `isDefault=true`로의 전환이면 기존 기본 해제. | ADDR-AC-11/12/14, (AC-03 재사용) |
| `void delete(OwnerType, Long ownerId, Long addressId)` | 소유 검증(404). 삭제 대상이 기본이면 승격 후보(가장 최근 1건) 조회해 `markDefault`. 후보 없으면 기본 없음. 비기본이면 단순 삭제. | ADDR-AC-07/08/09/11/12 |
| `AddressResponse setDefault(OwnerType, Long ownerId, Long addressId)` | 소유 검증(404). 기존 기본 해제 후 대상 `markDefault`. 이미 기본이어도 멱등하게 "정확히 1개" 보장. | ADDR-AC-05/06/11/12 |

내부 헬퍼 `private void clearCurrentDefault(OwnerType, Long ownerId)` — `findByOwnerIdAndOwnerTypeAndIsDefaultTrue` 결과가 있으면 `clearDefault()`. 동일 트랜잭션 내 실행으로 회원당 기본 1개 불변식 유지(ADDR-AC-03/05/06).

## 7. 컨트롤러 (backend-implementer)

경로만 다른 두 얇은 래퍼. 둘 다 `AddressService`에 `ownerType` 고정값을 넣어 위임(ADDR-AC-15).

### `auth/controller/BuyerAddressController.java`
- `@RestController @RequestMapping("/api/buyers/{ownerId}/addresses") @RequiredArgsConstructor`
- 호출 시 `OwnerType.BUYER` 전달.

### `auth/controller/SellerAddressController.java`
- `@RestController @RequestMapping("/api/sellers/{ownerId}/addresses")`
- 호출 시 `OwnerType.SELLER` 전달.

| 메서드 | 매핑 | 서비스 위임 | 응답 |
| --- | --- | --- | --- |
| 목록 | `GET /` | `list` | `ApiResponse.success(List<AddressResponse>, "...")` |
| 단건 | `GET /{addressId}` | `get` | `ApiResponse.success(...)` |
| 생성 | `POST /` (`@ResponseStatus(CREATED)`, `@Valid`) | `create` | `ApiResponse.createSuccess(...)` |
| 수정 | `PUT /{addressId}` (`@Valid`) | `update` | `ApiResponse.success(...)` |
| 삭제 | `DELETE /{addressId}` | `delete` | `ApiResponse.deleteSuccess("...")` |
| 기본지정 | `PATCH /{addressId}/default` | `setDefault` | `ApiResponse.success(...)` |

`auth/api/ApiResponse` 재사용(이미 success/createSuccess/deleteSuccess/fail 제공).

## 8. 구현 순서 · 완료 판정

| 단계 | 작업 | 담당 | 완료 판정 기준 | 충족 AC |
| --- | --- | --- | --- | --- |
| S1 | `OwnerType` enum + `Address` 엔티티 교정(`ownerId`/`ownerType`/`updatedAt`, `memberId` 제거) + 도메인 메서드 | backend-implementer | 컴파일 통과, 엔티티 빌더/팩토리 존재 | 기반(11~14) |
| S2 | `docs/_ddl.sql` `address` 갱신 + `ADR-004-address.md` 작성 | schema-doc-keeper | `SchemaValidationTest` 통과(`ddl-auto=validate`) | — |
| S3 | `AddressRepository`(파생 + 네이티브 정렬/승격 쿼리) | backend-implementer | 컴파일 통과, 네이티브 쿼리 바인딩 파라미터만 사용 | 01,03,05,07,08,10,11,12 |
| S4 | DTO 3종(Create/Update 요청 `@NotBlank`, Response) | backend-implementer | 컴파일 통과 | 04 |
| S5 | `AuthRestControllerAdvice`에 `ResponseStatusException` 핸들러 추가 | backend-implementer | 404가 상태대로 반환됨(cart advice와 동일) | 11,12 |
| S6 | `AddressService` 6개 공개 메서드 + `clearCurrentDefault` 헬퍼 | backend-implementer | 컴파일 통과, 모든 상태변경 `@Transactional` | 01~03,05~14 |
| S7 | `BuyerAddressController`/`SellerAddressController` | backend-implementer | 6개 엔드포인트 매핑, 각 `ownerType` 고정 위임 | 04,15 |
| S8 | `AddressServiceTest` + `AddressControllerTest`(AC ID 주석 참조) | test-author | 모든 ADDR-AC 테스트 작성·통과 | 01~15 |
| S9 | 전체 검증 게이트(`./mvnw test ...validate`, `cd front && npm run build`) | qa-verifier | 빌드·테스트·스키마 정합성 통과, API↔문서 교차 일치 | — |

> 의존 순서: S1 → S2(병행 가능, S1 결과 필요) → S3,S4,S5 → S6 → S7 → S8 → S9. S2는 S1의 엔티티 형태가 확정된 뒤 진행해야 `SchemaValidationTest`가 의미 있다.

## 9. 범위 외 (확인)

- 주문/결제(C)에서 기본배송지 소비, 행안부 도로명주소 백엔드 프록시 — 본 계획에 포함하지 않음(YAGNI).
- 프론트(`/mypage/addresses`, juso.go.kr 팝업)는 별도 프론트 작업 트랙. 본 계획은 백엔드 + AC + 스키마/문서 동기화 범위.

## 10. AC ↔ 산출물 추적 요약

| AC | 1차 충족 위치 |
| --- | --- |
| ADDR-AC-01 | `AddressService.create`(첫 배송지 자동 기본) |
| ADDR-AC-02 | `AddressService.create`(비기본 저장) |
| ADDR-AC-03 | `AddressService.create`/`clearCurrentDefault` |
| ADDR-AC-04 | DTO `@NotBlank` + `MethodArgumentNotValidException` advice |
| ADDR-AC-05 | `AddressService.setDefault` |
| ADDR-AC-06 | `AddressService.setDefault`(멱등) |
| ADDR-AC-07 | `AddressService.delete` + 승격 네이티브 쿼리 |
| ADDR-AC-08 | `AddressService.delete`(승격 후보 없음) |
| ADDR-AC-09 | `AddressService.delete`(비기본 삭제) |
| ADDR-AC-10 | `AddressRepository` 네이티브 정렬 쿼리(`list`) |
| ADDR-AC-11 | `findByIdAndOwnerIdAndOwnerType` empty → 404 |
| ADDR-AC-12 | 동일(미존재 → 404) |
| ADDR-AC-13 | `ownerType` 필터(소유자 격리) |
| ADDR-AC-14 | `Address.update`/`updatedAt` |
| ADDR-AC-15 | Buyer/Seller 컨트롤러의 `ownerType` 고정 위임 |
