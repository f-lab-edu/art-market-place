# 상품 상세 페이지 (Product Detail Page) — 설계

- 날짜: 2026-06-12
- 서브프로젝트: **A. 상품 상세 페이지** (전체 요청의 1/3; B 배송지, C 주문/결제는 별도 사이클)
- 도메인: `product`(조회) + `cart`(담기) — **백엔드 변경 없음, 프론트엔드 전용**

## 배경 / 범위

원 요청은 ① 상품 상세 페이지, ② 주문/주문내역 + 토스 결제, ③ 회원 배송지 관리 + 도로명주소 API
3개 독립 서브시스템이다. 본 spec은 **①만** 다룬다. 진행 순서는 A → B → C로 합의했다.

상세 페이지에 필요한 데이터·동작은 모두 기존 백엔드에 존재한다:

- `GET /api/products/{productId}` → 이름·설명·작가·치수(height/width/shape/material)·태그·가격·상태·메인/썸네일/상세 이미지 반환.
- 장바구니 담기(회원 `POST /api/buyers/{buyerId}/carts/0`, 게스트 `POST /api/guest/carts`)와 20분 예약 락(`ProductStatus ACTIVE↔RESERVED`)은 이미 구현.

따라서 **엔티티/스키마/백엔드 AC 변경 없음**. 락을 "주문 시점"으로 옮기는 모델 변경은 C(주문/결제)에서 정식으로 다룬다.

## 결정 사항 (사용자 확인)

- 20분 락: 담기·바로구매 시에만 (기존 동작 유지). 단순 조회는 락 걸지 않음. 락 모델 변경은 C.
- 두 버튼: 기존 cart API 그대로 연결. 바로구매 = 담기 성공 후 `/cart`로 이동(실제 주문/결제는 C).
- 레이아웃: 상단 좌우 2단(왼쪽 이미지 갤러리 / 오른쪽 구매 카드) + 하단 스크롤 섹션(상세 이미지 → 상세 설명 → 분류 표).
- 게스트 담기: 회원·게스트 모두 지원.
- 테스트: 프론트 테스트 하니스가 없어 이번엔 도입하지 않음. 검증은 `npm run build`.

## 컴포넌트

신규 라우트: `front/app/products/[productId]/page.tsx` (클라이언트 컴포넌트)

| 컴포넌트 | 위치 | 책임 |
| --- | --- | --- |
| `ProductImageGallery` | `components/products/product-image-gallery.tsx` | 메인+썸네일 이미지를 배열로 받아 좌우 화살표/썸네일 클릭으로 표시 이미지 전환 |
| `ProductPurchasePanel` | `components/products/product-purchase-panel.tsx` | 상품명·작가·가격·상태 배지 + 담기/바로구매 버튼. 담기 동작을 콜백으로 위임 |
| `ProductDetailSections` | `components/products/product-detail-sections.tsx` | 섹션 카드 3개: 상세 이미지 / 상세 설명 / 분류 표(height·width·shape·material·tags) |

`page.tsx`가 `getProduct`로 데이터를 로드하고 로딩 스켈레톤 / not-found / 정상 분기를 담당한다.

## 데이터 흐름 / 상태

- 진입 → `productAPI.getProduct(productId)`.
- 담기: `useAuth()`로 분기 — 로그인 회원(비-판매자)은 `cartAPI`, 비로그인은 `guestCartAPI`(`Guest-Token` localStorage 저장). 판매자는 구매 불가.
- 바로구매: 담기 성공 → `router.push('/cart')`.

### 상태별 표시

| `product.status` | 배지 | 담기/바로구매 |
| --- | --- | --- |
| `ACTIVE` | 구매 가능 | 활성 |
| `RESERVED` | 예약 중(다른 구매자) | 비활성 |
| `IMAGE_PENDING` / `IMAGE_FAILED` | 판매 준비 중 | 비활성 |

### 에러 처리

기존 `apiRequest`가 비-401 에러를 friendly message `alert`로 안내한다(409 락 충돌 포함). 상세 페이지는
이 패턴을 따르고(카트 페이지와 동일) 로딩 상태만 복구한다. `404`는 not-found 화면.

## 부수 변경

- `front/lib/types.ts`: `ProductSummary.status`에 `"RESERVED"` 추가, `CartResponse`에 `guestToken?` 추가.
- `front/lib/api.ts`: `guestCartAPI`(getCart/addProduct/removeProduct/clearCart, `Guest-Token` 헤더) + 게스트 토큰 매니저 추가.
- `front/app/page.tsx`: 상품 카드를 `/products/{id}` 상세로 링크.
- `front/app/cart/page.tsx`: 비로그인 + 게스트 토큰 보유 시 게스트 카트를 조회/조작하도록 최소 확장(게스트 바로구매 흐름이 끊기지 않도록).
- `docs/front/PRD.md`: 상세 페이지 항목 추가.

## 범위 외 (후속)

- 락 모델을 주문 시점으로 변경 → C.
- 실제 주문/결제/바로주문/주문내역, 토스 연동 → C.
- 회원 배송지 + 도로명주소 API → B.
- 연관 상품 추천, 리뷰 등 → 요청 외.

## 검증

```bash
cd front && npm run build
```
