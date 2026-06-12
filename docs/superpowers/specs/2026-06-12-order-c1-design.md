# 주문/주문내역 (C-1: 주문 도메인 + cart 락 마이그레이션) — 설계

- 날짜: 2026-06-12
- 서브프로젝트: **C. 주문/주문내역 + 토스 결제** 의 **1단계(C-1)**. (A 상품상세·B 배송지 완료)
- 본 spec 범위: cart 락 모델 마이그레이션 + 신규 `order` 도메인(생성/조회/취소/예약/만료) + 주문내역. **결제는 내부 상태 전이까지**(토스 실제 연동은 C-2 별도 spec).

## 배경 / 확정 결정 (사용자 확인)

- 락 모델: **주문 시점에 락**. cart 담기는 더 이상 상품을 `RESERVED`로 만들지 않는다. 상품 예약(20분)은 주문 생성 시 발생한다.
- 취소: **결제 후 환불까지** 지원(C-1은 상태 전이/예약 해제, 토스 환불 API 호출은 C-2).
- 배송지: 체크아웃에서 B의 저장 주소를 선택 → **주문에 스냅샷 복사**(이후 주소 변경/삭제와 무관하게 보존).
- 금액은 서버가 상품가로 계산(클라이언트 신뢰 안 함).
- 구매 주체는 buyer만.

## 0. 선행: cart 락 마이그레이션

- `CartService.addProduct`/`addGuestProduct`에서 `product.reserve()` 호출 제거. 담기는 순수 보관.
- 타 카트 락 충돌 검사(`assertProductNotLockedByOtherCart`)와 만료 기반 예약 해제 로직 제거: 상품 예약이 더 이상 cart에 결합되지 않는다.
- **카트는 영속 보관 리스트로 단순화**: 20분 만료/`expiresAt` 기반 예약 해제를 제거한다. 카트는 만료 없이 `ACTIVE`로 유지되고, 상품 가용성은 오직 `ProductStatus`(ACTIVE/RESERVED/SOLD_OUT)로만 판단한다. (되돌릴 수 있는 제품 결정 — spec 리뷰에서 이견 있으면 카트 만료 유지로 조정 가능.)
- 영향받는 cart AC(CART-AC-07/08/09/12/13/17/18 등 예약·락·만료 항목)를 "담기는 예약하지 않는다 / 카트는 만료 없는 보관소"로 재정의하고, `docs/cart/PRD.md` AC 표와 `CartServiceTest`를 함께 수정. 게스트 카트(CART-AC-15~18)도 동일 원칙으로 갱신.

## 1. 주문 도메인 모델 (`com.woobeee.artmarketplace.order`)

- `Order`: id, buyerId, status(`OrderStatus`), 배송지 스냅샷(recipientName, phoneNumber, zipcode, address1, address2), totalAmount(BigDecimal), tossOrderId(고유 문자열), tossPaymentKey(nullable), createdAt, updatedAt, paidAt(nullable), reservationExpiresAt.
- `OrderItem`: id, orderId, productId, 상품 스냅샷(productName, price), quantity(=1).
- `OrderStatus`: `PENDING`(생성·예약중·결제대기) → `PAID` → `CANCELED`(결제 전 취소) / `REFUNDED`(결제 후 취소) / `EXPIRED`(20분 미결제).
- 상품 전이: 주문 생성 `ACTIVE→RESERVED`(20분), 결제 성공 `RESERVED→SOLD_OUT`, 취소/환불/만료 `→ACTIVE`.
- 저장소: `OrderRepository`, `OrderItemRepository`. 목록/조인 조회는 네이티브 SQL(N+1 없이), 단순 조회는 파생 메서드.
- **도메인 경계**: order는 product(예약/판매 전이)·cart(항목 읽기/비우기)·auth(배송지 조회)에 의존한다. 엔티티 직접 결합 대신 각 도메인의 서비스 메서드를 통해 호출하고(필요 시 상품 전이는 ApplicationEvent 고려), `order` 패키지가 타 도메인 엔티티 내부에 침투하지 않도록 한다.

## 2. 주문 생성 (2경로)

- **장바구니 주문** `POST /api/buyers/{buyerId}/orders` (body: addressId): 현재 활성 카트 항목으로 주문 생성(여러 상품), 성공 시 카트 비우기.
- **바로 주문** `POST /api/buyers/{buyerId}/orders/direct` (body: productId, addressId): 단일 상품 즉시 주문.
- 공통 규칙: buyer 존재·활성 검증(아니면 404), 각 상품 `ACTIVE` 가용성 검증(아니면 400), 동일 상품이 다른 PENDING/PAID 주문에 잡혀 있으면 `409`, 배송지(본인 소유) 조회 후 스냅샷, 상품 RESERVED 전이, `tossOrderId` 발급, totalAmount 서버 계산, `reservationExpiresAt = now+20분`.

## 3. 결제 (C-1: 내부 전이)

- `POST /api/buyers/{buyerId}/orders/{orderId}/payments/confirm` (body: paymentKey, amount): C-1에서는 **내부 승인**(금액 일치·멱등·예약 만료 검증 후) `PENDING→PAID`, 상품 `SOLD_OUT`, paidAt 기록. C-2에서 토스 `/v1/payments/confirm` 실제 호출로 교체.
- 금액 불일치 `400`, 만료된 예약 `409/410`, 이미 PAID면 멱등 처리.

## 4. 주문 내역 (조회/취소)

- 목록 `GET /api/buyers/{buyerId}/orders` (최신순, 항목 포함).
- 상세 `GET /api/buyers/{buyerId}/orders/{orderId}`.
- 취소 `POST /api/buyers/{buyerId}/orders/{orderId}/cancel`: PENDING이면 즉시 `CANCELED`+예약 해제, PAID이면 `REFUNDED`+상품 `ACTIVE` (C-1은 상태 전이만, 토스 환불 호출은 C-2).
- 진입 시 만료된 PENDING 주문 lazy 처리(`EXPIRED`+예약 해제). cart 만료 패턴 차용.
- 소유자 불일치/미존재 `404`.

## 5. 프론트엔드 (C-1 범위)

- 체크아웃 `/checkout`: 주문 항목(카트 또는 ?productId), 배송지 선택(B 저장 주소, 기본배송지 기본 선택), 금액 표시, "결제하기"(C-1은 내부 confirm 호출로 PAID까지) → 결과 페이지.
- 주문 내역 `/mypage/orders` + 상세, 취소 버튼.
- A의 "바로 구매하기" → `/checkout?productId=...`, 장바구니 → `/checkout`.
- `lib/api.ts` `orderAPI`, `lib/types.ts` Order/OrderItem 타입.

## 6. 문서 / AC

- 신규 `docs/order/PRD.md` + `ORDER-AC-01..n` 인수기준 표.
- `docs/order/adr/`: 주문 상태머신, 락 이전(cart→order) 결정.
- `docs/cart/PRD.md` AC 수정(담기 비예약). `docs/_ddl.sql`(orders/order_items 테이블), `docs/ARCHITECTURE.md`, `docs/front/PRD.md` 갱신.

## C-2 (후속 spec, 본 문서 범위 외)

- 토스 결제위젯/SDK 프론트 연동, 백엔드 `/v1/payments/confirm` 실제 호출(test secret key), 결제취소(환불) API, successUrl/failUrl 페이지, 멱등/금액 검증 강화. 키: `TOSS_SECRET_KEY`/`NEXT_PUBLIC_TOSS_CLIENT_KEY`(토스 공개 테스트키).

## 검증

```bash
./mvnw test -Dspring.jpa.hibernate.ddl-auto=validate -Dspring.jpa.properties.hibernate.hbm2ddl.auto=validate
cd front && npm run build
```
