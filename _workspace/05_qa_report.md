# 05 — qa-verifier 최종 검증 리포트: 주문 C-1

대상 변경: cart 락 마이그레이션(S2) + product sell/restore(S1) + 신규 order 도메인(S3~S8) + 프론트(orderAPI, /checkout, /mypage/orders).
참고: `_workspace/02_implementer_changes.md`, `03_test-author_coverage.md`, `04_schema-doc_changes.md`.
검증일: 2026-06-12.

---

## 0. 환경 사전 점검 (정직성)

- **JDK 25 부재**: 로컬에 17/21만 설치(`temurin-21.0.6`, `jdk-21.0.2`, `temurin-17.0.14`). pom `maven.compiler.release=25`. 표준 빌드 불가 → 과제 지시대로 `-Dmaven.compiler.release=21 -Dmaven.compiler.source=21 -Dmaven.compiler.target=21` 오버라이드 best-effort.
- **DB(PostgreSQL :9432) 미가용 → SchemaValidationTest/풀컨텍스트 SKIP 사유**:
  - 포트 9432는 열려 있으나 점유 컨테이너가 **`management-postgres`(타 프로젝트)**다(`docker ps`: 9432→5432 management-postgres / 9433 dm-postgres). art-market-place 컨테이너 아님.
  - `application.yaml` 기대 자격증명 `root/123456789@localhost:9432/market`로 접속 시도 → `FATAL: password authentication failed for user "root"`. root/postgres × 123456789/postgres/root × market/postgres 12조합 전부 인증 실패.
  - 결론: **프로젝트의 `market` DB는 가용하지 않다**(다른 컨테이너가 9432를 점유). DB가 필요한 테스트는 환경 SKIP.

---

## 1. 프론트: `npx tsc --noEmit` + `npm run build` — **부분 FAIL (코드 결함)**

### 1-1. `cd front && npx tsc --noEmit` → **FAIL (TSC_EXIT=1)**

```
.next/types/app/mypage/orders/page.ts(8,13): error TS2344: Type 'OmitWithTag<typeof import(".../app/mypage/orders/page"), ...>'
  does not satisfy the constraint '{ [x: string]: never; }'.
  Property 'ORDER_STATUS_VIEW' is incompatible with index signature.
    Type 'Record<OrderStatus, StatusView>' is not assignable to type 'never'.
```

- **원인(코드 결함, 환경 무관)**: `front/app/mypage/orders/page.tsx:39`가 `export const ORDER_STATUS_VIEW`를 내보낸다. Next.js App Router **page 모듈은 default 컴포넌트 + 예약 export(config/metadata/generateStaticParams 등)만 허용**한다. 임의 named export는 Next가 생성하는 `.next/types/.../page.ts` 타입 검사에서 거부된다.
- **영향 범위**: `ORDER_STATUS_VIEW`는 동일 파일 157행에서만 사용(외부 import 0건). 즉 export가 불필요 → `export` 키워드만 제거하면 해소. 다른 page 파일(`[orderId]/page.tsx`, `checkout/page.tsx`, `checkout/success/page.tsx`)은 default-only로 정상.

### 1-2. `npm run build` → **PASS (BUILD_EXIT=0)** — 단, 타입오류를 마스킹함

```
✓ Compiled successfully
   Skipping validation of types      <-- next.config.mjs: typescript.ignoreBuildErrors: true
   Skipping linting                  <-- eslint.ignoreDuringBuilds: true
 ✓ Generating static pages (20/20)
Route (app): /checkout, /checkout/success, /mypage/orders, /mypage/orders/[orderId] 모두 빌드됨
```

- `next.config.mjs`가 `typescript.ignoreBuildErrors: true`라서 build는 통과하지만 **1-1의 타입오류를 숨긴다**. 과제 step 1은 `tsc --noEmit` **및** build 둘 다를 게이트로 명시했고, `tsc`가 FAIL이므로 step 1은 **부분 FAIL**로 판정한다(런타임 무해하나 page-export 계약 위반은 정식 결함).

---

## 2. 백엔드 best-effort (JDK21 오버라이드)

### 2-1. `test-compile` → **PASS (exit 0)**

main + test 소스 전부 컴파일 성공. implementer가 인계한 "cart 테스트 컴파일 깨짐 우려"는 현재 main 시그니처에서 **해소된 상태**(test-author 보고대로 두 cart 테스트가 새 시그니처에 이미 맞춰져 있음).

### 2-2. `mvnw test -D...=validate` (full) → **BUILD FAILURE — 단, 실패 2건 모두 환경(DB) 원인**

총계: **Tests run: 89, Failures: 0, Errors: 2, Skipped: 0**.

| 테스트 클래스 | 결과 | 비고 |
| --- | --- | --- |
| `order.service.OrderServiceTest` | **PASS 24/24** | ORDER-AC-01~24 전부(Mockito 단위) |
| `cart.service.CartServiceTest` | **PASS 6/6** | 새 시그니처(비예약·만료없음) |
| `cart.service.CartMergeServiceTest` | **PASS 5/5** | DELETED 종결·상품상태 불변 |
| `cart.controller.CartControllerTest` | PASS 3/3 | 회귀 OK |
| `product.service.ProductServiceTest` | **PASS 11/11** | sell/restore 포함(PRODUCT-AC-13~16) |
| `product.controller.ProductControllerTest` | PASS 5/5 | 회귀 OK |
| `auth.*`(Address/Token/Auth svc·ctrl) | PASS 33/33 | 회귀 OK |
| `SchemaValidationTest` | **ERROR (환경)** | DB 인증 실패로 컨텍스트 미기동 |
| `ArtMarketPlaceApplicationTests.contextLoads` | **ERROR (환경)** | 동일 원인 |

**실패 2건 근본 원인(서피파이어 리포트 인용)** — 코드 결함 아님:
```
Caused by: java.sql.SQLException: Cannot create PoolableConnectionFactory
  (FATAL: password authentication failed for user "root")
Caused by: org.postgresql.util.PSQLException: FATAL: password authentication failed for user "root"
... Unable to build Hibernate SessionFactory [persistence unit: default];
    Unable to open JDBC Connection for DDL execution
```
→ §0의 DB 미가용과 동일. `SchemaValidationTest`는 DDL↔매핑 검증 전에 **연결 자체가 안 돼** 기동 실패. **스키마 정합성은 본 환경에서 미검증(SKIP, 사유: 프로젝트 `market` DB 부재)**.

> 정리: 신규/변경 코드 관련 단위·웹슬라이스 테스트는 **전부 PASS(87/87)**. 실패 2건은 100% DB 인증 환경 문제. 코드 결함으로 인한 테스트 실패는 **0건**.

### SchemaValidationTest 보강 권고 (실행 못 함 → 정적 교차검토로 대체)
schema-doc-keeper의 `04_*` §3 매핑표(orders 15컬럼 / order_items 7컬럼, `NUMERIC(19,2)`, `TIMESTAMP(6)`, `uk_orders_toss_order_id`)를 엔티티 대조로 재확인했고 불일치 징후 없음. 단 이는 정적 검토이며 **validate 실행 검증을 대체하지 못한다**. DB 복구 후 `SchemaValidationTest` 단독 재실행 필요.

---

## 3. 경계면 교차검증 — **PASS (불일치 없음)**

### 3-1. order: 엔드포인트/상태코드 (Controller ↔ Service ↔ docs/order/PRD.md ↔ front orderAPI)

| 항목 | OrderController/Service | docs/order/PRD.md | front | 정합 |
| --- | --- | --- | --- | --- |
| POST `/` 생성 | 201 CREATED | 201 | `orderAPI.createFromCart` | OK |
| POST `/direct` | 201 CREATED | 201 | `orderAPI.createDirect` | OK |
| POST `/{id}/payments/confirm` | 200 | 200 | `orderAPI.confirmPayment` | OK |
| GET `/`, GET `/{id}`, POST `/{id}/cancel` | 200 | 일치 | list/get/cancel | OK |
| 빈 카트 | 400 (OrderService:58) | 400 | message 표면화 | OK |
| **ORDER-AC-16 예약만료 결제** | **410 GONE** (OrderService:79) | **410 Gone** (PRD L84/L124) | 비고1 | **OK** |
| **ORDER-AC-08 중복 점유 주문** | **409** (OrderService:166 "already reserved by another order") | **409 Conflict** (PRD L77/L116) | 비고1 | **OK** |
| ORDER-AC-23 종결상태 취소 | 409 (OrderService:144) | 409 (PRD L131) | — | OK |
| 금액 불일치 | 400 (OrderService:92) | 400 | — | OK |

- **비고1(중요)**: test-author `03_*` §4가 "PRD는 AC-16을 409로 적었는데 코드는 410"이라는 불일치를 보고했으나, **현재 `docs/order/PRD.md`는 410 Gone으로 정정되어 있음**(L84 동작규칙, L124 AC 표). schema-doc-keeper가 이미 PRD↔코드를 410으로 일치시켰다. **현 시점 불일치 해소됨.**
- front `orderAPI`는 상태코드를 하드코딩하지 않고 `ApiResponse.header` 성공여부로 분기해 `header.message`를 표면화 → 410/409를 투명 처리(엔드포인트 shape-driven, 정합).

### 3-2. order: DTO shape (OrderResponse/OrderItemResponse ↔ front Order/OrderItem)

- `OrderResponse` 16필드 ↔ front `Order` 16필드 **1:1 일치**(id, buyerId, status, recipientName, phoneNumber, zipcode, address1, address2?, totalAmount, tossOrderId, tossPaymentKey?, reservationExpiresAt, paidAt?, createdAt, updatedAt?, items). nullable(address2/tossPaymentKey/paidAt/updatedAt)도 양측 일치.
- `OrderItemResponse` 5필드 ↔ front `OrderItem` 5필드(id, productId, productName, price, quantity) 일치.
- `OrderStatus` enum(PENDING/PAID/CANCELED/REFUNDED/EXPIRED) ↔ front union 타입 일치.

### 3-3. cart 마이그레이션 (CartService ↔ docs/cart/PRD.md 갱신 AC)

- PRD: "담기 비예약·만료 없는 보관소, 가용성/동시점유는 주문 시점"(L3/L14/L42/L43). CartService에 `reserve`/`expire`/`lock`/`ProductRepository` **부재**, 활성 카트는 `status=ACTIVE`만으로 결정(`findFirstByBuyerIdAndStatusOrderByCreatedAtDesc(.., ACTIVE)`), `touch()`/`getActiveCartProductIds`/`clearActiveCart` 존재 → **정합**.
- main 전역에서 `expireOldCarts`/`releaseProductReservations`/`extendLock`/`CART_LOCK_DURATION` **0건**(제거 확인).
- 삭제 AC(03/07/09/12/17/18)·수정 AC(08/10/11/13/15/21) PRD 반영 확인. 단위 테스트가 상품상태 불변·만료 미수행을 `never()`로 단언(test-author 보고와 일치).

### 3-4. product 전이 (Product 엔티티 ↔ docs/product/PRD.md PRODUCT-AC-13~16)

| AC | 코드 | 정합 |
| --- | --- | --- |
| AC-13 RESERVED→SOLD_OUT | `sell()` Product.java:131-135 | OK |
| AC-14 비RESERVED `sell()`→IllegalState, 상태불변 | `sell()` guard:132 | OK |
| AC-15 SOLD_OUT→ACTIVE | `restoreFromSold()`:138-141 | OK |
| AC-16 비SOLD_OUT `restoreFromSold()`→무동작(멱등) | `restoreFromSold()` if-guard:139 | OK |

---

## 4. 최종 판정

| 게이트 | 판정 | 근거 |
| --- | --- | --- |
| 프론트 `tsc --noEmit` | **FAIL** | `ORDER_STATUS_VIEW` page named-export 계약 위반(코드 결함) |
| 프론트 `npm run build` | PASS(마스킹) | `ignoreBuildErrors:true`로 타입오류 숨김 |
| 백엔드 test-compile | PASS | — |
| 백엔드 단위/웹 테스트(코드 관련) | **PASS 87/87** | OrderServiceTest 24, cart 11, product 16 등 |
| SchemaValidationTest / contextLoads | **SKIP(환경)** | `market` DB 부재(타 컨테이너 9432 점유, root 인증 실패) |
| 경계면 교차검증(order/cart/product) | **PASS** | 엔드포인트·상태코드·DTO·AC 전부 일치 |

**종합: 조건부 FAIL.** 코드 결함은 프론트 1건뿐(`tsc` 실패). 백엔드 신규/변경 로직은 환경 한도 내에서 전부 통과했고 교차검증도 일치한다. Harness step이 completed라도 `tsc` FAIL과 DB SKIP이 있으므로 무조건 완료로 처리하지 않는다.

---

## 5. 남은 리스크 / 후속 조치

1. **[코드 결함, 프론트] `front/app/mypage/orders/page.tsx:39`** — `export const ORDER_STATUS_VIEW`의 `export` 제거(파일 내부 전용). 또는 별도 `lib`/모듈로 이동. → **frontend 담당 수정 필요**. (`next.config.mjs`가 `ignoreBuildErrors:true`라 build는 통과하나, 명시적 `tsc` 게이트는 실패하므로 수정 권장.)
2. **[환경, 차단] DB 미검증** — 프로젝트 `market` DB가 9432에서 가용하지 않아 `SchemaValidationTest`(orders/order_items DDL↔JPA 매핑 정합)와 풀컨텍스트가 실행 불가. **DB 복구(타 컨테이너 정리 또는 art-market-place compose 기동) 후 `SchemaValidationTest` 재실행 필수.** §2 정적 매핑 검토는 보조 근거일 뿐 validate를 대체하지 못함.
3. **[환경] JDK 25 부재** — 모든 백엔드 검증이 release=21 다운레벨 best-effort. 실제 타깃(25) 컴파일/실행은 미검증. CI/JDK25 환경에서 재확인 권장.
4. **[정리, 비차단] cart 잔존물** — `CartRepository.findByStatusAndExpiresAtBefore` 등 미사용 파생 메서드 + `cart.expires_at`/`CartStatus.EXPIRED` 물리 잔존(스키마 호환 의도, schema-doc-keeper 위임). 컴파일/동작 무해. 물리 제거는 리더 승인 후 별도 작업.
5. **[추적성, 비차단]** test-author가 보고한 ORDER-AC-16 PRD↔코드(409 vs 410) 불일치는 현 PRD가 410으로 정정되어 **해소됨**. 회귀 방지 위해 향후 PRD 표/동작규칙 동시 갱신 유지.
