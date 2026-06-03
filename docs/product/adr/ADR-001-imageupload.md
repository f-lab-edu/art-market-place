# ADR-001. 상품 이미지는 Presigned 직접 업로드 + 트랜잭션 커밋 후 이동으로 처리한다

- 상태: 적용
- 범위: product

## 맥락

상품 이미지는 대용량일 수 있어 애플리케이션 서버가 직접 중계하면 부담이 크다. 또한 상품 등록 트랜잭션이 실패/롤백될 수 있으므로, 실제 상품 경로로의 파일 이동은 등록이 확정된 뒤에 일어나야 고아 객체나 불일치를 막을 수 있다.

## 결정

### 업로드

- 클라이언트는 `POST /api/products/images`로 **Presigned PUT URL**을 받아 스토리지에 직접 업로드한다.
- temp key 형식: `temp/products/{uuid}/{sanitized-filename}` (`ProductImageStorageService.createPresignedUploadUrl`).
- 파일명은 경로 제거 + 안전 문자만 허용하도록 sanitize한다.

### 커밋 후 이동

- 상품 등록은 temp key를 받아 처리하고, 이동은 `ProductImagesRegisteredEvent`로 분리한다.
- `ProductImageStorageEventListener`가 `@TransactionalEventListener`로 처리한다:
  - `AFTER_COMMIT`: temp → `products/{productId}/...`로 copy 후 temp 삭제, 이어서 `productService.activateProduct(productId)`.
  - `AFTER_ROLLBACK`: temp 객체를 조용히 삭제(`deleteAllQuietly`).
- key 검증: 이동 대상은 반드시 `temp/products/` 접두사여야 하며, 아니면 `400`(`validateTempProductFileKey`).

### 부분 실패 처리

- 이동 중 예외가 나면 이미 copy된 대상 객체를 정리한 뒤 예외를 다시 던진다(`moveTempFilesToProduct`의 보상 처리).
- 리스너에서 이동이 실패하면 상품을 이미지 실패 상태로 표시(`markProductImageFailed`)하고, `POST /api/products/{productId}/images` 복구 API로 재시도한다.

## 영향

- 등록 응답은 이미지 이동 완료를 기다리지 않는다(커밋 후 비동기 이벤트). 이동 결과는 상품 상태로 반영된다.
- 스토리지에 temp 잔여 객체가 생길 수 있으므로 실패 경로에서 정리/복구를 보장한다.

## 대안 (기각)

- 등록 트랜잭션 내에서 동기 이동: 외부 스토리지 I/O를 DB 트랜잭션에 묶어 트랜잭션이 길어지고, 롤백 시 이미 옮긴 파일 정리가 어렵다.
