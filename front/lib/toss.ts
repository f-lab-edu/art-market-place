// 토스페이먼츠 결제위젯(v2 SDK) 로드/초기화 헬퍼.
// SSR 가드: 브라우저에서만 동작한다. client key는 NEXT_PUBLIC_TOSS_CLIENT_KEY,
// 미설정 시 토스 공개 테스트 client key로 폴백한다.
import { loadTossPayments, type TossPaymentsWidgets } from "@tosspayments/tosspayments-sdk"

// 토스 문서 공개 테스트 client key (폴백).
const FALLBACK_TOSS_CLIENT_KEY = "test_ck_docs_Ovk5rk1EwkEbP0W43n07xlzm"

export const TOSS_CLIENT_KEY =
  process.env.NEXT_PUBLIC_TOSS_CLIENT_KEY || FALLBACK_TOSS_CLIENT_KEY

// {tossOrderId → 우리 주문 PK} 매핑 저장 키 prefix.
// 토스 successUrl은 tossOrderId만 돌려주므로, 주문 생성 시 매핑을 저장해두고
// success 페이지에서 우리 orderId(PK)를 복원해 confirmPayment를 호출한다.
const ORDER_MAP_PREFIX = "toss:order:"

export const rememberOrderMapping = (tossOrderId: string, orderId: number) => {
  if (typeof window === "undefined") {
    return
  }
  try {
    sessionStorage.setItem(`${ORDER_MAP_PREFIX}${tossOrderId}`, String(orderId))
  } catch {
    // sessionStorage 사용 불가(프라이빗 모드 등) — 매핑 없이 진행, success에서 폴백 조회.
  }
}

export const recallOrderId = (tossOrderId: string): number | null => {
  if (typeof window === "undefined") {
    return null
  }
  try {
    const raw = sessionStorage.getItem(`${ORDER_MAP_PREFIX}${tossOrderId}`)
    if (raw == null) {
      return null
    }
    const id = Number(raw)
    return Number.isFinite(id) ? id : null
  } catch {
    return null
  }
}

export const forgetOrderMapping = (tossOrderId: string) => {
  if (typeof window === "undefined") {
    return
  }
  try {
    sessionStorage.removeItem(`${ORDER_MAP_PREFIX}${tossOrderId}`)
  } catch {
    // noop
  }
}

// 결제위젯 인스턴스 초기화. customerKey는 구매자 식별자(회원 PK 기반).
// SSR 환경에서 호출 시 명시적으로 에러를 던진다(가드).
export const initTossWidgets = async (
  customerKey: string
): Promise<TossPaymentsWidgets> => {
  if (typeof window === "undefined") {
    throw new Error("토스 결제위젯은 브라우저에서만 사용할 수 있습니다.")
  }
  const tossPayments = await loadTossPayments(TOSS_CLIENT_KEY)
  return tossPayments.widgets({ customerKey })
}

// customerKey 규약: 회원 PK를 토스 허용 포맷(영숫자/일부특수문자)으로 변환.
export const buildCustomerKey = (memberId: number): string =>
  `buyer_${memberId}`
