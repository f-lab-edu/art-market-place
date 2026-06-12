# ADR-001. 주문 생명주기를 OrderStatus 상태 머신으로 관리하고 전이는 엔티티 메서드로만 수행한다

- 상태: 적용
- 범위: order

## 맥락

주문은 생성(예약·결제대기) → 결제 완료, 또는 결제 전/후 취소, 미결제 시 자동 만료까지 여러 생명주기를 거친다. 각 전이는 상품 상태 전이(`RESERVED`/`SOLD_OUT`/`ACTIVE`)와 짝을 이루므로, 잘못된 전이(예: 이미 결제된 주문 재결제, 만료 주문 결제)는 데이터 정합성을 깬다. 전이 규칙을 한 곳에 가두고 서비스가 그 규칙만 호출하도록 해야 한다.

## 결정

`OrderStatus` enum으로 상태 머신을 정의하고, 전이는 `Order` 엔티티 메서드로만 수행한다.

- 상태: `PENDING`(생성·예약중·결제대기), `PAID`(결제 완료), `CANCELED`(결제 전 취소), `REFUNDED`(결제 후 취소), `EXPIRED`(20분 미결제 lazy 만료).
- 전이도(단방향, `PENDING`만 분기 시작점):

  ```
                  생성(2경로)
                      |
                      v
     ┌──────────  PENDING  ───────────┐
     │ pay()          │ cancel()      │ expire() (now > reservationExpiresAt)
     v                v                v
    PAID          CANCELED          EXPIRED
     │            (상품 ACTIVE)     (상품 ACTIVE)
     │ refund()
     v
   REFUNDED
   (상품 ACTIVE)
  ```

- 전이 메서드(불변식 포함, 위반 시 `IllegalStateException`):
  - `create(...)` → `PENDING`으로 시작, `reservationExpiresAt = now + 20분`.
  - `pay(paymentKey, paidAt)` → **`PENDING`일 때만** `PAID`. `tossPaymentKey`/`paidAt` 기록.
  - `cancel()` → **`PENDING`일 때만** `CANCELED`.
  - `refund()` → **`PAID`일 때만** `REFUNDED`.
  - `expire()` → **`PENDING`일 때만** `EXPIRED`.
  - `isExpiredAt(now)` → `status == PENDING && reservationExpiresAt < now`.
- 서비스(`OrderService`)는 전이 메서드가 던지는 `IllegalStateException`을 도메인 advice에서 HTTP 코드(주로 `409 Conflict`)로 변환한다.
- **lazy 만료**: 별도 스케줄러를 두지 않는다. 주문 접근(목록/상세/취소/결제) 진입 시 `expireIfNeeded`가 `isExpiredAt(now)`인 `PENDING` 주문을 `expire()`로 전이하고 상품 예약을 해제한다. cart 만료 패턴을 차용한다.

## 상품 상태와의 연동

주문 전이는 항상 상품(`ProductStatus`) 전이와 짝을 이루며, 상품 전이는 `ProductService` 예약 API를 통해서만 수행한다(엔티티 직접 조작 금지, ADR-003 참조).

| 주문 전이 | 상품 전이 |
| --- | --- |
| 생성(`PENDING`) | `ACTIVE → RESERVED` (20분) |
| `pay()` (`PENDING→PAID`) | `RESERVED → SOLD_OUT` |
| `cancel()` (`PENDING→CANCELED`) | `RESERVED → ACTIVE` (해제) |
| `refund()` (`PAID→REFUNDED`) | `SOLD_OUT → ACTIVE` (복구) |
| `expire()` (`PENDING→EXPIRED`) | `RESERVED → ACTIVE` (해제) |

## 근거

- 전이 규칙을 엔티티에 가둬, 잘못된 상태 전이를 불변식으로 막고 서비스 분기를 단순화한다.
- 만료를 lazy로 처리해 스케줄러/배치 인프라 의존을 없앤다(cart와 동일 원칙).
- 이미 `PAID`인 주문 재결제는 멱등 처리(전이 없이 동일 응답)해 결제 재시도/중복 콜백에 안전하다.

## 트레이드오프 / 한계

- 만료는 누군가 주문/결제 API에 진입할 때만 회수된다. 아무도 접근하지 않으면 `RESERVED` 상품과 `PENDING` 주문이 만료 시각 이후에도 잠시 남는다(다음 진입 시 해제).
- C-1에서 환불(`refund()`)은 상태 전이 + 상품 복구까지만 수행하고 토스 환불 API 실호출은 하지 않는다(C-2).

## 향후 과제

- 트래픽 증가 시: 만료 회수를 스케줄러/이벤트로 보완.
- C-2: 토스 `/v1/payments/confirm` 실연동, 환불 API 호출, 결제 실패(`failUrl`) 경로 상태 처리.
