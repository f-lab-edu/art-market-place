# PRD — front (프론트엔드)

`front`는 백엔드 API를 사용해 사용자 화면을 제공하는 Next.js 14 애플리케이션이다. 이 문서는 화면이 제공해야 할 **제품 목표·사용자 여정·범위**를 정의한다. 디렉터리 구조, API 호출/토큰 규칙, 스타일·컴포넌트 규칙 등 구현 기준은 [`../FRONTEND.md`](../FRONTEND.md)에 있다.

- 코드: `front/`
- 전역 맥락: [`../_global/PRD.md`](../_global/PRD.md)

## 목표

- 방문자가 마켓플레이스 홈에서 상품을 탐색하고, 기술 블로그를 읽을 수 있다.
- 사용자가 Google 인증으로 구매자/판매자로 가입·로그인한다.
- 판매자가 이미지와 함께 상품을 등록한다.
- 인증 상태(토큰/역할)에 따라 화면과 동작이 달라진다.

## 사용자 여정

### 인증
- 로그인/회원가입 시작 화면에서 백엔드의 시작 API로 `authorizationUrl`을 받아 Google로 이동한다.
- `/auth/google/callback`에서 `code`/`state`를 `POST /api/auth/callback-google`로 교환해 토큰을 받는다(Authorization Code + PKCE).
- 회원가입은 유형 선택(`/signup`) → 구매자(`/signup/buyer`) / 판매자(`/signup/seller`)로 분기한다.
- 성공 후 기본 이동 위치는 마켓플레이스 홈(`/`).

### 상품 탐색 (홈)
- 통합 검색어(`q`), 작가(`artist`), 태그(`tag`)로 활성 상품을 탐색한다.
- 목록 이미지는 object key를 직접 조합하지 않고 API가 내려준 presigned URL을 사용한다.

### 상품 상세 (`/products/[productId]`)
- 홈 상품 카드(이미지·상품명)를 누르면 `/products/{id}` 상세로 이동한다.
- `GET /api/products/{id}` 응답으로 화면을 구성한다. 백엔드 추가 변경은 없다.
- 레이아웃: 상단 좌우 2단 — 왼쪽 **이미지 갤러리**(메인+썸네일을 한 배열로 합쳐 좌우 화살표/썸네일로 전환), 오른쪽 **구매 카드**(상품명·작가·가격·상태 배지·태그·바로구매·담기). 하단 스크롤 섹션: 상세 이미지 → 상세 설명 → 분류 표(높이·너비·형태·재질·태그).
- 상태 배지/버튼: `ACTIVE`만 구매 가능, `RESERVED`는 "예약 중", `IMAGE_PENDING`/`IMAGE_FAILED`는 "판매 준비 중"으로 담기/바로구매를 비활성화한다.
- **담기**: 로그인 회원(비판매자)은 회원 카트, 비로그인은 게스트 카트(`POST /api/guest/carts`, `Guest-Token`)로 담는다. 판매자 계정은 구매할 수 없다.
- **바로 구매하기**: `/checkout?productId={id}`로 이동해 단일 상품을 바로 주문한다. **담기**(카트 경유)는 `/cart`에서 "주문하기"로 `/checkout`(카트 항목 전체)로 이어진다.

### 상품 등록 (판매자)
- `/products/new`에서 이미지 Presigned URL 발급 → 스토리지 직접 `PUT` 업로드 → temp image key로 `POST /api/products` 호출 순서로 등록한다.
- 텍스트 입력 draft는 `localStorage`에 1시간 TTL로 저장하고 등록 성공 시 삭제한다(파일 입력은 복원하지 않음).

### 장바구니 (구매자)
- 홈 상품 카드의 **담기** 버튼으로 상품을 장바구니에 담는다. 담기는 `cartId=0`(현재 활성 장바구니)으로 `POST /api/buyers/{buyerId}/carts/0`을 호출한다. 담기 버튼은 로그인한 비판매자에게만 노출한다.
- 비회원(게스트)은 상품 상세 페이지에서 담을 수 있으며, 게스트 카트(`/api/guest/carts`, `Guest-Token`)로 동작한다. 게스트 토큰은 첫 담기 응답에서 발급받아 `localStorage`에 저장하고 이후 요청 헤더로 전달한다.
- `/cart`는 로그인 회원이면 `GET /api/buyers/{buyerId}/carts/0`, 게스트 토큰 보유 시 `GET /api/guest/carts`로 현재 장바구니를 조회한다. 카트 응답에는 `productId`만 있으므로 각 항목을 `GET /api/products/{id}`로 보강해 이름·가격·이미지를 표시한다.
- 담기는 더 이상 상품을 예약하지 않고 카트는 만료되지 않으므로(C-1), 예약 카운트다운/만료 재조회 UI는 두지 않는다. 상품 가용성은 상태 배지로 표시한다.
- 개별 상품 삭제(`DELETE .../products/{productId}`)와 전체 비우기(`DELETE .../carts/{cartId}`, 확인 다이얼로그), 그리고 "주문하기"(→ `/checkout`)를 제공한다.
- 담을 수 없는 상태(400)·미존재(404)는 `apiRequest`의 안내(alert)로 처리한다. 상세 규칙은 [`../cart/PRD.md`](../cart/PRD.md).

### 마이페이지 — 배송지 관리 (`/mypage/addresses`)
- 로그인 회원(구매자/판매자 모두)이 자신의 배송지를 목록 조회·추가·수정·삭제하고 기본배송지를 지정한다.
- `useAuth()`의 `memberId`+`role`(`isSeller`)로 역할별 경로(`/api/buyers/{ownerId}/addresses` 또는 `/api/sellers/{ownerId}/addresses`)를 분기해 호출한다.
- 목록은 기본배송지를 맨 앞(기본 배지)에 두고 최신순으로 보여준다. 삭제는 확인 다이얼로그로 처리한다.
- 필수 입력: 수령인·연락처·우편번호·도로명주소. 선택: 별칭·상세주소. 우편번호/도로명주소는 행정안전부 도로명주소 JS 팝업(juso.go.kr)으로 자동 채우고 상세주소만 직접 입력한다(승인키 `NEXT_PUBLIC_JUSO_CONFIRM_KEY`).
- 백엔드 계약은 [`../auth/PRD.md`](../auth/PRD.md)의 배송지 엔드포인트·기본배송지 규칙을 따른다.

### 체크아웃 / 주문 (`/checkout`, C-2 토스 결제위젯)
- 진입: 카트 "주문하기"(`/checkout`, 활성 카트 항목 전체) 또는 상품 상세 "바로 구매하기"(`/checkout?productId={id}`, 단일 상품).
- 주문 항목(이름·가격·이미지)·금액을 표시하고, 저장된 본인 배송지(`GET /api/buyers/{buyerId}/addresses`)를 선택한다(기본배송지 기본 선택).
- 결제 흐름(토스 결제위젯, C-2):
  1. **주문 생성**: "결제하기"가 먼저 주문을 생성한다(`POST /api/buyers/{buyerId}/orders` 또는 `/direct`, body `addressId`[+`productId`]). 응답의 `orderId`·`tossOrderId`·`totalAmount`를 보관한다.
  2. **위젯 결제 요청**: 토스 결제위젯(`NEXT_PUBLIC_TOSS_CLIENT_KEY`)을 렌더링하고 `requestPayment`를 호출한다. `orderId`는 주문의 `tossOrderId`, `amount`는 서버 계산 `totalAmount`, `successUrl`/`failUrl`을 전달한다.
  3. **successUrl confirm**: 결제 인증 성공 시 토스가 `successUrl`로 `paymentKey`/`orderId`/`amount`를 돌려준다. 콜백 화면이 결제 승인(`POST .../orders/{orderId}/payments/confirm`, body `paymentKey`+`amount`)을 호출해 `PAID`로 확정하고 완료(주문 내역) 화면으로 이동한다.
  4. **failUrl**: 결제 인증 실패/취소 시 토스가 `failUrl`로 에러 코드·메시지를 돌려준다. 생성된 주문은 `PENDING`으로 남아 20분 후 만료되거나 사용자가 취소할 수 있다.
- 오류 처리: 비가용 상품(400)·동일 상품 점유(409)·배송지 미존재(404)·금액 불일치(400)·결제 만료(410)·토스 결제 실패(400)는 `apiRequest` 안내로 처리한다. 백엔드 계약은 [`../order/PRD.md`](../order/PRD.md)와 [`../order/adr/ADR-004-toss.md`](../order/adr/ADR-004-toss.md).

### 마이페이지 — 주문 내역 (`/mypage/orders`, C-1)
- 로그인 구매자가 자신의 주문을 최신순으로 조회한다(`GET /api/buyers/{buyerId}/orders`, 항목 포함). 상세는 `GET .../orders/{orderId}`.
- 주문 상태(`PENDING`/`PAID`/`CANCELED`/`REFUNDED`/`EXPIRED`)와 항목·배송지 스냅샷·금액을 표시한다.
- 취소 버튼(`POST .../orders/{orderId}/cancel`): `PENDING`→취소, `PAID`→환불(C-1은 상태 전이까지). 종결 상태(409)는 안내로 처리한다.

### 블로그
- `/blog` 목록, `/blog/[postId]` 상세를 제공한다.
- 요청에 언어 정보(`ko-KR`/`en-US`)를 포함해 다국어 콘텐츠를 표시한다([`../blog/adr/ADR-002-i18n.md`](../blog/adr/ADR-002-i18n.md)).

## 인증 상태 처리

- access/refresh token, `memberId`, `role`을 `localStorage`에 저장한다.
- `role`로 판매자 전용 UI(상품 등록 등) 노출을 제어한다([`../auth/adr/ADR-003-member.md`](../auth/adr/ADR-003-member.md)).
- 인증 만료 시 `POST /api/auth/refresh-tokens`로 재발급을 시도하고, 실패하면 토큰을 제거한다.

## 범위와 제약

- 현재 화면 범위: 홈/상품 탐색, 상품 상세, 상품 등록, 로그인·회원가입·로그아웃, 장바구니(회원·게스트), 체크아웃/주문(`/checkout`), 마이페이지 배송지 관리·주문 내역(`/mypage/orders`), 블로그 목록/상세, Google callback, (작업 중) chat.
- 다크/라이트 모드 전환(`next-themes`)을 제공한다.
- `API_BASE_URL`은 `NEXT_PUBLIC_API_BASE_URL`이 없으면 `http://localhost:8000`.
- 토스 결제위젯은 `NEXT_PUBLIC_TOSS_CLIENT_KEY`(공개 테스트 클라이언트 키)를 사용한다.
- 빌드 검증은 `cd front && npm run build`. `next/font`의 Google Fonts 조회로 네트워크 차단 시 빌드가 실패할 수 있다.

## 비기능 요구사항

- API 응답은 백엔드의 `ApiResponse` 규약(`header.isSuccessful`/`message`)을 기준으로 성공/실패를 처리한다([`../_common/adr/ADR-002-apiresponse.md`](../_common/adr/ADR-002-apiresponse.md)).
- 공통 호출 로직은 `lib/api.ts`, 타입은 `lib/types.ts`로 모은다.
- UI는 `components/ui/`의 기존 컴포넌트를 우선 재사용한다.
