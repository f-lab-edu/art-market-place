# 03 — test-author 커버리지 (회원 배송지 관리, auth 도메인)

- 날짜: 2026-06-12
- 담당: test-author
- AC 출처: `docs/auth/PRD.md` → `## 인수 기준 — 배송지 (Acceptance Criteria)` (`ADDR-AC-01 .. ADDR-AC-15`)
- 구현 출처: `_workspace/02_implementer_changes.md` (실제 시그니처/엔드포인트)
- 작성 테스트:
  - `src/test/java/com/woobeee/artmarketplace/auth/service/AddressServiceTest.java` (서비스 단위, Mockito — CartServiceTest 스타일)
  - `src/test/java/com/woobeee/artmarketplace/auth/controller/AddressControllerTest.java` (`@WebMvcTest` — CartControllerTest/AuthControllerTest 스타일)

> 로컬 JDK 25 미설치로 컴파일/실행은 qa-verifier 담당. 본 작업은 시그니처 정합에 집중함.

## AC ↔ 테스트 메서드 매핑

| AC | 테스트 클래스 | 테스트 메서드 | 핵심 단언 |
| --- | --- | --- | --- |
| ADDR-AC-01 | AddressServiceTest | `createFirstAddressStoresAsDefault` | 첫 배송지는 `isDefault=true` 강제, 기존 기본 해제 조회 없음(`existsByOwnerIdAndOwnerType=false`) |
| ADDR-AC-02 | AddressServiceTest | `createNonDefaultWhenAlreadyHasAddressesKeepsExistingDefault` | 기존 보유 + `isDefault=false` → 저장 엔티티 `isDefault=false`, 기본 해제 미수행 |
| ADDR-AC-03 | AddressServiceTest | `createDefaultWhenAlreadyHasDefaultClearsExistingDefault` | `isDefault=true` 생성 시 기존 기본 `clearDefault()`, 신규 기본 1개 |
| ADDR-AC-04 | AddressControllerTest | `createWithBlankRecipientNameReturnsBadRequest`, `createWithBlankAddress1ReturnsBadRequest` | `@NotBlank` 위반 → 400 + advice 메시지, 서비스 위임 안 함 |
| ADDR-AC-05 | AddressServiceTest | `setDefaultOnNonDefaultPromotesItAndClearsExistingDefault` | 대상 `markDefault`, 기존 기본 `clearDefault` |
| ADDR-AC-06 | AddressServiceTest | `setDefaultOnAlreadyDefaultStaysDefaultIdempotently` | 이미 기본 대상에 멱등 — 결과 기본 1개 유지 |
| ADDR-AC-07 | AddressServiceTest | `deleteDefaultPromotesMostRecentRemainingAddress` | 기본 삭제 후 `findPromotionCandidate` 후보 `markDefault` 승격 |
| ADDR-AC-08 | AddressServiceTest | `deleteLastDefaultLeavesNoDefault` | 승격 후보 없음 → 기본 없음(어떤 것도 markDefault 안 됨) |
| ADDR-AC-09 | AddressServiceTest | `deleteNonDefaultKeepsExistingDefault` | 비기본 삭제 시 승격 후보 조회 자체 미수행(`never`) |
| ADDR-AC-10 | AddressServiceTest | `listReturnsDefaultFirstThenMostRecentOrder` | 기본 우선·최신순 순서 `containsExactly(5,9,8)`, `ownerType.name()` 위임 |
| ADDR-AC-11 | AddressServiceTest | `accessOtherOwnersAddressReturnsNotFound` | 소유자 불일치(empty) → get/update/delete/setDefault 모두 404 |
| ADDR-AC-12 | AddressServiceTest | `accessMissingAddressReturnsNotFound` | 미존재 → 404 `HttpStatus.NOT_FOUND` |
| ADDR-AC-13 | AddressServiceTest | `addressIsolatedByOwnerTypeForSameOwnerId` | 동일 ownerId 라도 BUYER 범위 조회/단건은 SELLER 배송지 미노출(격리) |
| ADDR-AC-14 | AddressServiceTest | `updateAppliesChangedFieldsAndRefreshesUpdatedAt`, `updateWithDefaultTransitionClearsExistingDefault` | 필드 반영 + `updatedAt` 갱신; 기본 전환 시 기존 기본 해제 |
| ADDR-AC-15 | AddressControllerTest | `buyersPathDelegatesWithOwnerTypeBuyer`, `sellersPathDelegatesWithOwnerTypeSeller` | 동일 ownerId 라도 buyers→BUYER, sellers→SELLER 로 위임(반대 타입 호출 `never`) |

## 커버리지 요약

- ADDR-AC-01 ~ ADDR-AC-15 **전 항목 커버**. 미커버 AC 없음.
- 서비스 단위(생성/기본규칙/삭제승격/정렬/소유격리/수정/404): `AddressServiceTest` 14개 메서드.
- 컨트롤러(검증 400 + 역할별 위임): `AddressControllerTest` 4개 메서드.

## 시그니처 정합 메모

- `AddressService` 시그니처는 모두 `(OwnerType ownerType, Long ownerId, ...)` 첫 인자 — 02 문서와 일치 확인.
- 네이티브 쿼리 메서드(`findOwnedOrderedByDefaultAndRecent`, `findPromotionCandidate`)의 `ownerType` 인자는 `OwnerType.name()`(String). 테스트 스텁도 `"BUYER"` / `OwnerType.BUYER.name()` 문자열로 매칭함.
- `delete`는 반환값 없음(`void`) — 컨트롤러는 `ApiResponse.deleteSuccess(null, "Address deleted")`(2-arg, data=null). 02 메모 반영해 서비스 테스트에서 반환값 단언 없이 상호작용/상태로 검증.
- `Address` 엔티티는 setter 없음 → 픽스처는 `Address.create(...)` 정적 팩토리 + `ReflectionTestUtils.setField(.., "id", ..)` 로 PK 주입(CartServiceTest 패턴 재사용).
- 컨트롤러 테스트는 `@WebMvcTest({BuyerAddressController, SellerAddressController})` + `@Import(AuthRestControllerAdvice)`; auth WebMvcTest 관례대로 `TokenStore`/`BuyerRepository`/`SellerRepository` MockitoBean 등록.

## 후속(qa-verifier)

- 전체 게이트: `./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate`, `cd front && npm run build`.
- 테스트가 동작 결함을 드러내면 test-author 가 임의 수정하지 않고 backend-implementer/리더에 보고(프로세스 규칙).
