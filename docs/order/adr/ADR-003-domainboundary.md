# ADR-003. order는 product/cart/auth에 동기 서비스 호출로만 의존한다 (엔티티 침투 금지)

- 상태: 적용
- 범위: order (order → product/cart/auth 단방향 의존)

## 맥락

주문 생성·결제·취소는 본질적으로 여러 도메인을 가로지른다. 상품 가격·가용성을 읽고 예약/판매/해제 전이를 일으키며(product), 활성 장바구니 항목을 읽고 비우고(cart), 회원 배송지를 스냅샷으로 복사한다(auth). 신규 `order` 도메인이 이들 도메인 엔티티에 직접 침투하면 도메인 경계(CLAUDE.md 핵심 규칙)가 무너지고 양방향 결합이 생긴다.

## 결정

`order`는 타 도메인 **엔티티를 import 하지 않고**, 각 도메인이 공개한 **서비스 메서드/DTO**를 통해서만 협력한다. 의존 방향은 `order → {product, cart, auth}` 단방향만 신설한다(역방향 금지).

| 협력 | 호출 방식 | 비고 |
| --- | --- | --- |
| order → product (가격·가용성 조회, 예약/판매/해제/복구 전이) | `ProductService` 공개 메서드: `getActivePriceForOrder`, `getProductName`(readOnly), `reserveForOrder`, `sellForOrder`, `releaseForOrder`(멱등), `restoreSoldForOrder`(멱등) | product가 상태 머신 소유. `Product` 엔티티 직접 접근 금지. 전이 메서드는 호출 트랜잭션에 합류해 주문과 원자적으로 커밋/롤백. |
| order → cart (활성 카트 항목 읽기, 비우기) | `CartService` 공개 메서드: `getActiveCartProductIds(buyerId)`, `clearActiveCart(buyerId)` | `CartProduct` 직접 접근 금지. |
| order → auth (배송지 스냅샷) | `AddressService.get(BUYER, buyerId, addressId)` → `AddressResponse` | 소유자 검증·404 포함. `Address` 엔티티 미접근. 스냅샷은 Order 5컬럼(`recipientName`/`phoneNumber`/`zipcode`/`address1`/`address2`)에 평면 복사. |
| order → auth (buyer 활성) | `BuyerRepository.findById().filter(isActive)` | cart와 동일 패턴. |

### 동기 호출을 택한 이유 (이벤트 대신)

상품 전이를 `ApplicationEvent`로 단방향화하는 방안도 검토했으나(설계 §3 옵션), C-1에서는 **동기 서비스 호출**을 택한다.

- 주문 생성은 가격·가용성을 **동기적으로** 읽어야 totalAmount 서버 계산과 가용성 검증을 같은 트랜잭션에서 끝낼 수 있다.
- 예약/판매/해제 전이가 주문 저장과 **하나의 트랜잭션**으로 원자적이어야 부분 상태(주문은 생겼는데 상품 예약 안 됨)가 남지 않는다. 동기 호출은 호출 트랜잭션에 합류(기본 전파)해 함께 롤백된다.
- 신규 `ApplicationEvent`를 두지 않는다. cart 병합용 `MemberAuthenticatedEvent`(auth→cart)와 달리 order의 상품 전이는 원자성이 핵심이라 동기가 적합하다.

## 근거

- 서비스/DTO 경유로 `order`가 타 도메인 내부 구조에 결합되지 않아, 각 도메인이 자기 불변식(상품 상태 머신, 배송지 소유 검증)을 독점 소유한다.
- 동기·단일 트랜잭션이라 주문-상품-카트 상태가 항상 정합하게 커밋/롤백된다.

## 트레이드오프 / 한계

- 동기 호출은 order 트랜잭션에 product/cart/auth 처리 비용을 합산한다. 항목 수가 적은 현재는 문제되지 않으나, 대량 주문/외부 결제(C-2)가 들어오면 일부 전이를 이벤트(`AFTER_COMMIT` + 보상)로 분리하는 것을 검토한다.
- product에 order 전용 공개 API(`*ForOrder`)가 늘었다. 의미는 reserve/sell/release/restore로 좁게 유지해 결합 표면을 최소화한다.

## 향후 과제

- C-2 토스 실연동 시 결제 승인은 외부 호출이 끼므로 결제 트랜잭션 경계를 재검토(외부 호출 후 상태 전이 분리, 멱등 키).
- 결합도가 커지면 상품 전이(reserve/sell/release/restore)를 order 발행 이벤트 → product 리스너로 단방향화.
