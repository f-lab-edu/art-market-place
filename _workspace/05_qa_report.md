# 05 — qa-verifier 최종 검증 리포트 (회원 배송지 관리, auth 도메인)

- 날짜: 2026-06-12
- 담당: qa-verifier
- 대상: 회원 배송지 관리(B) — auth 도메인 백엔드 + 프론트(`/mypage/addresses`)
- 입력: `_workspace/02~04_*.md`, 실제 소스/테스트/문서, front `addressAPI`/`Address` 타입/페이지
- 이전 리포트: 없음(최초 실행) → 회귀 비교 대상 없음

## 환경 사실 (결론 해석에 필수)

| 항목 | 상태 |
| --- | --- |
| JDK | 로컬에 17·21만 존재. **JDK 25 부재**. `pom`은 `release=25` → 표준 `./mvnw test` 컴파일 불가. |
| 컴파일/테스트 실행 | `-Dmaven.compiler.release=21 -Dsource=21 -Dtarget=21` 오버라이드로 best-effort 수행(JDK 21). |
| 포트 9432 | 컨테이너 점유 중이나 **프로젝트 DB가 아님**. 떠 있는 건 `management-postgres`(타 프로젝트). |
| `market` DB / `root` 계정 | **사용 불가**. `PGPASSWORD=123456789 psql -h localhost -p 9432 -U root -d market` → `FATAL: password authentication failed for user "root"`. docker exec psql도 role `root`/`postgres`/`market` 모두 부재. |
| 프로젝트 기대 컨테이너 | `.docker-compose/docker-compose.yml`의 `market-db`(postgres:18, root/123456789/market). **미기동** — 9432가 타 컨테이너에 점유되어 충돌. |
| 조치 판단 | 타 프로젝트 컨테이너 중지/포트 재매핑은 파괴적 → **사용자 승인 없이 미수행**. DB 의존 테스트는 SKIP 처리. |

---

## 단계별 결과

### 1. 프론트 게이트 — PASS

명령: `cd front && npx tsc --noEmit && npm run build`

- `npx tsc --noEmit` → **TSC_EXIT=0** (타입 에러 없음).
- `npm run build` (Next.js 14.2.35) → **✓ Compiled successfully**, 17개 라우트 정적/동적 생성 완료.
  - 신규 라우트 확인: `○ /mypage/addresses` (6.86 kB), `ƒ /mypage/addresses/juso-callback`.

### 2. 백엔드 best-effort (release=21)

#### 2a. clean test-compile — PASS
명령: `./mvnw -o clean test-compile -Dmaven.compiler.release=21 ...`
- **BUILD SUCCESS**. main 143개 + test 13개 소스 전량 재컴파일(`javac release 21`).
- 신규 Address 코드(entity/OwnerType/repository/service/2 controller/3 DTO/advice) + 신규 테스트 2종 참조·문법 정합 확인.

#### 2b. 신규 AC 테스트 (DB 불필요) — PASS
명령: `./mvnw test ... -Dtest='AddressServiceTest,AddressControllerTest'`
```
Tests run: 4,  Failures: 0, Errors: 0, Skipped: 0 -- AddressControllerTest
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0 -- AddressServiceTest
Tests run: 18, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```
- ADDR-AC-01 ~ ADDR-AC-15 단위/웹 레이어 **전 항목 PASS**. (AddressServiceTest=Mockito, AddressControllerTest=@WebMvcTest → DB 불요.)

#### 2c. 도메인 전체 회귀 (SchemaValidationTest 제외) — PASS (신규+기존 모두 그린)
명령: `./mvnw test ... -Dtest='!SchemaValidationTest'`
- 그린: AddressController(4), AddressService(14), TokenGenerateController(3), AuthController(4), TokenService(4), AuthService(4), ProductController(5), ProductService(11), CartController(3), CartService(10), CartMergeService(5).
- advice 변경(`AuthRestControllerAdvice`에 `ResponseStatusException` 핸들러 추가)이 기존 auth 컨트롤러 테스트(AuthControllerTest/TokenGenerateControllerTest)에 **회귀 없음** 확인.

#### 2d. SchemaValidationTest — SKIP (환경: DB 미접속). 코드 결함 아님.
명령: `./mvnw test ... -Dtest='SchemaValidationTest'` → BUILD FAILURE
실패 로그(원문 인용):
```
Cannot create PoolableConnectionFactory (FATAL: password authentication failed for user "root")
Caused by: org.postgresql.util.PSQLException: FATAL: password authentication failed for user "root"
... Failed to initialize JPA EntityManagerFactory ... Unable to open JDBC Connection for DDL execution
```
- 컨텍스트가 **DB 연결 단계에서 실패** → 스키마 검증(validate) 로직까지 도달 못 함.
- 원인 = **환경(타 컨테이너가 9432 점유, 프로젝트 계정 인증 실패)**, JPA 매핑 불일치 아님.
- 따라서 `Address.java` ↔ `_ddl.sql` 정합의 런타임 validate 통과는 **이번 환경에서 미입증**(정적 대조는 3항에서 수행, 일치).

#### 2e. ArtMarketPlaceApplicationTests — SKIP (환경: DB 미접속). 기존 테스트, 미수정.
- `Tests run: 1, Errors: 1`. 표면 메시지: `No qualifying bean of type 'AddressRepository'` → 그러나 상위 원인은 **JPA EntityManagerFactory가 DB 미접속으로 미기동** → 모든 JpaRepository 빈 부재(AddressRepository 포함). git상 **미수정 파일**이며 풀 컨텍스트 부팅 = DB 필요. 본 변경의 결함 아님.

---

## 3. 경계면 교차 검증 (API ↔ 문서 ↔ 프론트) — PASS

### 3a. 엔드포인트 경로
| 기능 | 컨트롤러(`Buyer/SellerAddressController`) | docs/auth/PRD.md | front `addressAPI` |
| --- | --- | --- | --- |
| 목록 | `GET /api/{buyers|sellers}/{ownerId}/addresses` | `GET /api/{role}/{ownerId}/addresses` | `list()` → `addressBasePath` |
| 단건 | `GET .../{addressId}` | 동일 | `get()` |
| 생성 | `POST ...` (201 CREATED) | 동일 | `create()` (POST) |
| 수정 | `PUT .../{addressId}` | 동일 | `update()` (PUT) |
| 삭제 | `DELETE .../{addressId}` | 동일 | `remove()` (DELETE) |
| 기본지정 | `PATCH .../{addressId}/default` | 동일 | `setDefault()` (PATCH) |

→ 경로·HTTP 메서드·상태코드(생성 201) **완전 일치**. role 분기: 프론트 `isSeller ? "SELLER" : "BUYER"` → `sellers/buyers` 세그먼트 ↔ 백엔드 `OWNER_TYPE` 고정 위임. 일치.

### 3b. 응답 DTO 필드 (`AddressResponse` ↔ front `Address`)
백엔드 `AddressResponse`: `id, name, recipientName, phoneNumber, zipcode, address1, address2, isDefault, createdAt, updatedAt` (10필드).
front `Address`: 위 10필드 + `ownerId, ownerType`(2필드 추가).
- **불일치 항목 1건(경미/비위험):** front `Address`에 `ownerId`/`ownerType`이 있으나 백엔드 응답에는 없음. 직렬화 시 해당 두 필드는 `undefined`로 들어옴.
  - 영향: 프론트 페이지(`page.tsx`)는 `id/name/recipientName/phoneNumber/zipcode/address1/address2/isDefault`만 사용 → `ownerId/ownerType` 미참조. **런타임 영향 없음**(타입은 `optional`이 아니지만 API 응답을 `as Address[]`로 단언하고 미사용이라 빌드/동작 무탈, 실제 tsc/build PASS).
  - 권고(비차단): front `Address`의 `ownerId/ownerType`을 optional로 낮추거나 응답 미포함 의도를 주석화. 백엔드가 의도적으로 소유자 식별자를 응답에서 제외(경로로 이미 식별)하는 설계와 정합.

### 3c. 요청 DTO 필드 (`AddressCreate/UpdateRequest` ↔ front `AddressCreate/UpdateRequest`)
- 필수: `recipientName, phoneNumber, zipcode, address1` (백엔드 `@NotBlank` ↔ PRD `필수` ↔ front trim 후 전송). 일치.
- 선택: `name, address2`(nullable), `isDefault`(default false). 일치.

### 3d. 스키마 정적 대조 (`Address.java` ↔ `docs/_ddl.sql`)
`_ddl.sql` `address` 12컬럼 + `idx_address_owner(owner_id, owner_type)`:
`id IDENTITY PK / name / recipient_name NN / phone_number NN / zipcode NN / address1 NN / address2 / is_default NN / owner_id BIGINT NN / owner_type VARCHAR(10) NN / created_at TS(6) / updated_at TS(6)`.
- 엔티티 매핑(필드·nullable·타입·길이)과 **1:1 일치**. `member_id` 제거 반영됨.
- 단, 위 일치는 **정적 대조**다. 런타임 `hbm2ddl=validate` 통과는 DB 미접속으로 미입증(2d 참조).

---

## 최종 판정

| 게이트 | 판정 |
| --- | --- |
| 프론트 tsc + build | **PASS** |
| 백엔드 clean test-compile (release=21) | **PASS** |
| 신규 AC 테스트 18건 (ADDR-AC-01~15) | **PASS** |
| 도메인 전체 회귀 (DB 불요분, 63건) | **PASS** |
| SchemaValidationTest | **SKIP (DB 미접속 — 환경)** |
| ArtMarketPlaceApplicationTests | **SKIP (DB 미접속 — 환경, 기존/미수정)** |
| 표준 게이트 `./mvnw test`(release=25, validate) | **실행 못 함 (JDK 25 부재)** |
| API↔문서↔프론트 교차 | **PASS** (경미 불일치 1건, 비차단) |

**조건부 통과(CONDITIONAL PASS).** 코드/테스트/문서/프론트 정합은 입증되었고 신규 18 AC + 기존 회귀 모두 그린이다. 다만 **두 가지는 본 환경에서 입증 불가**다:
1. JDK 25 표준 게이트 미실행(로컬 JDK 25 부재) — release=21 best-effort로 대체.
2. 런타임 스키마 validate 미입증(9432가 타 프로젝트 컨테이너에 점유, `market`/`root` 미사용).

## 남은 리스크 / 후속

- **R1 (중):** `SchemaValidationTest` 런타임 validate 미입증. `Address.java`↔`_ddl.sql` 정적 대조는 일치하나, 실제 PostgreSQL 스키마와의 검증은 프로젝트 DB(`market-db`) 기동 후 release=25(또는 21) 게이트로 재확인 필요. → 사용자 승인 시 9432 점유 컨테이너 정리 또는 포트 재매핑 후 재실행.
- **R2 (저, 비차단):** front `Address` 타입의 `ownerId/ownerType`이 백엔드 응답에 없음(미사용이라 무해). optional화 권고.
- **R3 (저):** JDK 25 미설치로 `release=25` 바이트코드 특이성은 검증 못 함. Java 25 신규 문법/프리뷰 기능을 쓰지 않았다면(현 코드 기준 미사용) 21↔25 컴파일 동등성 리스크는 낮음.
