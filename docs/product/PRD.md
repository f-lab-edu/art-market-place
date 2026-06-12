# PRD — product (상품/이미지)

`product` 도메인은 상품 목록 조회, 상품 등록, 상품 이미지 업로드/복구를 담당한다.

- 베이스 경로: `/api/products`
- 코드: `com.woobeee.artmarketplace.product`
- 전역 맥락: [`../_global/PRD.md`](../_global/PRD.md)

## 목표

- 판매자가 상품을 등록하고 이미지를 S3 호환 스토리지에 직접 업로드한다.
- 구매자/방문자가 활성 상품을 통합 검색·필터로 조회한다.
- 이미지 이동 실패 등 부분 실패를 복구할 수 있다.

## 상품 모델

- `Product`(상태 `ProductStatus`), `ProductImage`(타입 `ProductImageType`), 태그 `Tag`와 연결 `ProductTag`.
- `ProductStatus`: `IMAGE_PENDING`, `ACTIVE`, `RESERVED`, `SOLD_OUT`, `IMAGE_FAILED`. 주문 생성 시 `ACTIVE→RESERVED`로 예약되고, 결제 완료 시 `RESERVED→SOLD_OUT`, 취소/환불/만료 시 `→ACTIVE`로 복구된다([`../order/PRD.md`](../order/PRD.md)). 예약/판매 전이는 모두 주문 도메인이 `ProductService`의 예약 API를 통해 호출하며, 상태 머신은 product가 소유한다([`adr/ADR-002-productstatus.md`](adr/ADR-002-productstatus.md)).
- 전이 메서드: `reserve()`(ACTIVE→RESERVED), `releaseReservation()`(RESERVED→ACTIVE, 멱등), `sell()`(RESERVED→SOLD_OUT), `restoreFromSold()`(SOLD_OUT→ACTIVE, 멱등). 잘못된 전이는 `IllegalStateException`(단, 멱등 복구 메서드는 조건 불충족 시 무동작).
- 저장소: 단순 CRUD는 Spring Data JPA(`ProductRepository`, `ProductImageRepository`, `TagRepository`, `ProductTagRepository`), 커스텀 목록 조회는 로우 쿼리(Native SQL)로 작성한다. 기존 `ProductRepositoryImpl`/`ProductQueryRepositoryImpl`의 QueryDSL 구현은 로우 쿼리로 마이그레이션 대상([`../_global/adr/ADR-001-postgresql.md`](../_global/adr/ADR-001-postgresql.md)).

## 핵심 기능 (엔드포인트)

| 기능 | 메서드 · 경로 |
| --- | --- |
| 상품 목록 조회 | `GET /api/products` (page, size, q, artist, tag) |
| 상품 단건 조회 | `GET /api/products/{productId}` |
| 이미지 Presigned 업로드 URL 발급 | `POST /api/products/images` |
| 상품 등록 | `POST /api/products` |
| 상품 이미지 수동 복구 | `POST /api/products/{productId}/images` |

### 상품 목록 조회 규칙

- 활성 상품만 최신순으로 조회한다.
- `q`(통합 검색): 상품명, 상품설명, 치수/형태/재료, 판매자 nickname, 태그명 기준.
- `artist`: 판매자 nickname 필터. `tag`: 태그명 필터.
- 이미지·태그·판매자 nickname을 batch 조회해 목록 응답으로 조합한다.
- 응답은 이미지 object key(보관용)와 브라우저 표시용 Presigned download URL을 함께 포함한다.

### 상품 등록 입력

- 필수: 상품명, 상품설명, 치수, 형태, 재료, 가격, 대표 이미지(temp image key).

## 이미지 업로드 흐름

1. 클라이언트가 `POST /api/products/images`로 업로드용 Presigned PUT URL을 발급받는다. key는 `temp/products/{uuid}/{파일명}` 형식이다.
2. 클라이언트가 temp 경로에 직접 업로드한다.
3. 상품 등록 시 temp image key를 함께 전달한다.
4. **트랜잭션 커밋 이후**(`@TransactionalEventListener(AFTER_COMMIT)`) temp 객체를 `products/{productId}/...` 경로로 이동(copy 후 temp 삭제)하고 상품을 활성화한다.
5. 이동 실패 시 상품을 이미지 실패 상태로 표시하고, `POST /api/products/{productId}/images` 복구 API로 재시도한다. 롤백 시(`AFTER_ROLLBACK`) temp 객체를 정리한다.

상세: [`adr/ADR-001-imageupload.md`](adr/ADR-001-imageupload.md).

## 인수 기준 (Acceptance Criteria)

각 항목은 테스트로 커버한다(프로세스 규칙은 `CLAUDE.md`). 동작/계약 변경 시 이 표를 먼저 갱신하고 테스트를 함께 수정한다.

| ID | 인수 기준 (Given–When–Then) | 커버 테스트 |
| --- | --- | --- |
| PROD-AC-01 | 목록 조회는 활성 상품만 최신순으로 반환한다 | `ProductServiceTest` |
| PROD-AC-02 | `q`는 상품명·상품설명·치수/형태/재료·판매자 nickname·태그명을 통합 검색한다 | `ProductServiceTest` |
| PROD-AC-03 | `artist`는 판매자 nickname으로, `tag`는 태그명으로 필터링한다 | `ProductServiceTest` |
| PROD-AC-04 | 목록 응답은 이미지 object key와 presigned download URL을 함께 포함한다 | `ProductServiceTest` |
| PROD-AC-05 | 이미지 Presigned 발급 시 key는 `temp/products/{uuid}/{파일명}` 형식이다 | `ProductServiceTest` |
| PROD-AC-06 | 상품 등록 시 필수 입력(상품명·설명·치수·형태·재료·가격·대표 이미지)이 누락되면 `400`을 반환한다 | `ProductControllerTest` |
| PROD-AC-07 | 등록 트랜잭션 커밋 후 temp 객체를 `products/{productId}/...`로 이동하고 상품을 `ACTIVE`로 활성화한다 | `ProductServiceTest` |
| PROD-AC-08 | 이미지 이동이 실패하면 상품을 `IMAGE_FAILED`로 표시하고 복구 API로 재시도할 수 있다 | `ProductServiceTest` |
| PROD-AC-09 | 이동/복구 대상 key가 `temp/products/` 접두사가 아니면 `400`을 반환한다 | `ProductServiceTest` |
| PROD-AC-10 | 등록 트랜잭션이 롤백되면 업로드된 temp 객체를 정리한다 | `ProductServiceTest` |
| PROD-AC-11 | 단건 조회는 상태와 무관하게 상품을 반환하며(예: 주문에 예약된 `RESERVED`), 이미지·태그·판매자 nickname을 포함한다 | `ProductServiceTest` |
| PROD-AC-12 | 존재하지 않는 상품을 단건 조회하면 `404`를 반환한다 | `ProductServiceTest` |
| PRODUCT-AC-13 | `RESERVED` 상품에 `sell()`을 호출하면 `SOLD_OUT`으로 전이한다(결제 완료 연동) | `ProductServiceTest` |
| PRODUCT-AC-14 | `RESERVED`가 아닌(예: `ACTIVE`/`SOLD_OUT`) 상품에 `sell()`을 호출하면 `IllegalStateException`을 던지고 상태를 바꾸지 않는다 | `ProductServiceTest` |
| PRODUCT-AC-15 | `SOLD_OUT` 상품에 `restoreFromSold()`를 호출하면 `ACTIVE`로 복구한다(환불 연동) | `ProductServiceTest` |
| PRODUCT-AC-16 | `SOLD_OUT`이 아닌 상품에 `restoreFromSold()`를 호출하면 상태를 바꾸지 않는다(멱등, 무동작) | `ProductServiceTest` |

## 비기능 요구사항

- 이미지 업로드는 Presigned URL 기반 직접 업로드를 우선한다([`../_global/adr/ADR-004-minio.md`](../_global/adr/ADR-004-minio.md)).
- 목록 조회는 로우 쿼리(Native SQL)로 작성하고, 이미지·태그·판매자 nickname은 배치(IN) 조회로 합쳐 N+1을 피한다.
- 예외는 `ProductRestControllerAdvice`로 일관 처리한다.
