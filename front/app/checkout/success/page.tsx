"use client"

import Link from "next/link"
import { useSearchParams } from "next/navigation"
import { Suspense, useCallback, useEffect, useRef, useState } from "react"
import { AlertCircle, CheckCircle2, Home, Loader2 } from "lucide-react"

import { Button } from "@/components/ui/button"
import { orderAPI } from "@/lib/api"
import { useAuth } from "@/hooks/use-auth"
import { forgetOrderMapping, recallOrderId } from "@/lib/toss"

type ConfirmState =
  | { phase: "loading" }
  | { phase: "success"; orderId: number }
  | { phase: "error"; message: string }

function SuccessContent() {
  const searchParams = useSearchParams()
  const { loading: authLoading, memberId } = useAuth()

  // 토스 successUrl 쿼리: paymentKey, orderId(=tossOrderId), amount
  const paymentKey = searchParams.get("paymentKey")
  const tossOrderId = searchParams.get("orderId")
  const amountParam = searchParams.get("amount")
  const amount = amountParam != null ? Number(amountParam) : NaN

  const [state, setState] = useState<ConfirmState>({ phase: "loading" })
  // StrictMode/리렌더로 confirm이 중복 호출되지 않도록 가드.
  const confirmedRef = useRef(false)

  const confirm = useCallback(async () => {
    if (memberId == null) {
      setState({ phase: "error", message: "로그인 정보를 확인할 수 없습니다." })
      return
    }
    if (!paymentKey || !tossOrderId || !Number.isFinite(amount)) {
      setState({ phase: "error", message: "결제 정보가 올바르지 않습니다." })
      return
    }

    // tossOrderId → 우리 주문 PK 복원. 매핑이 없으면 주문 목록에서 폴백 조회.
    let orderId = recallOrderId(tossOrderId)
    try {
      if (orderId == null) {
        const orders = await orderAPI.list(memberId)
        orderId = orders.find((o) => o.tossOrderId === tossOrderId)?.id ?? null
      }
      if (orderId == null) {
        setState({ phase: "error", message: "결제에 해당하는 주문을 찾을 수 없습니다." })
        return
      }

      // 백엔드 confirm: 우리 orderId(PK)를 path로, paymentKey/amount를 body로 전달.
      // 백엔드가 토스 /v1/payments/confirm을 호출하고 PENDING→PAID 전이한다.
      const paid = await orderAPI.confirmPayment(memberId, orderId, {
        paymentKey,
        amount,
      })
      forgetOrderMapping(tossOrderId)
      setState({ phase: "success", orderId: paid.id })
    } catch (e) {
      const message = e instanceof Error ? e.message : "결제 승인에 실패했습니다."
      setState({ phase: "error", message })
    }
  }, [memberId, paymentKey, tossOrderId, amount])

  useEffect(() => {
    if (authLoading) {
      return
    }
    if (confirmedRef.current) {
      return
    }
    confirmedRef.current = true
    void confirm()
  }, [authLoading, confirm])

  if (authLoading || state.phase === "loading") {
    return (
      <section className="mx-auto max-w-md px-4 py-16 sm:px-6">
        <div className="flex flex-col items-center gap-5 rounded-md border bg-muted/30 px-6 py-10 text-center">
          <Loader2 className="h-12 w-12 animate-spin text-primary" />
          <div className="space-y-1">
            <p className="text-lg font-semibold">결제를 확인하고 있습니다</p>
            <p className="text-sm text-muted-foreground">
              잠시만 기다려 주세요. 결제 승인을 처리 중입니다.
            </p>
          </div>
        </div>
      </section>
    )
  }

  if (state.phase === "error") {
    return (
      <section className="mx-auto max-w-md px-4 py-16 sm:px-6">
        <div className="flex flex-col items-center gap-5 rounded-md border bg-muted/30 px-6 py-10 text-center">
          <AlertCircle className="h-14 w-14 text-destructive" />
          <div className="space-y-1">
            <p className="text-lg font-semibold">결제 승인에 실패했습니다</p>
            <p className="text-sm text-muted-foreground">{state.message}</p>
          </div>
          <div className="flex w-full flex-col gap-2 sm:flex-row">
            <Button asChild variant="outline" className="flex-1">
              <Link href="/mypage/orders">주문 내역</Link>
            </Button>
            <Button asChild className="flex-1">
              <Link href="/cart">장바구니로</Link>
            </Button>
          </div>
        </div>
      </section>
    )
  }

  return (
    <section className="mx-auto max-w-md px-4 py-16 sm:px-6">
      <div className="flex flex-col items-center gap-5 rounded-md border bg-muted/30 px-6 py-10 text-center">
        <CheckCircle2 className="h-14 w-14 text-primary" />
        <div className="space-y-1">
          <p className="text-lg font-semibold">결제가 완료되었습니다</p>
          <p className="text-sm text-muted-foreground">
            주문이 정상적으로 접수되었습니다. 주문 내역에서 상세 정보를 확인하실 수 있습니다.
          </p>
        </div>
        <div className="flex w-full flex-col gap-2 sm:flex-row">
          <Button asChild className="flex-1">
            <Link href={`/mypage/orders/${state.orderId}`}>주문 상세 보기</Link>
          </Button>
          <Button asChild variant="outline" className="flex-1">
            <Link href="/mypage/orders">주문 내역</Link>
          </Button>
        </div>
        <Button asChild variant="ghost" size="sm">
          <Link href="/">계속 쇼핑하기</Link>
        </Button>
      </div>
    </section>
  )
}

export default function CheckoutSuccessPage() {
  return (
    <main className="min-h-screen bg-background text-foreground">
      <header className="sticky top-0 z-30 border-b bg-background/95 backdrop-blur">
        <div className="flex h-16 items-center justify-between px-4">
          <Button asChild variant="ghost" size="sm" className="h-9 px-2.5 font-semibold">
            <Link href="/">
              <Home className="h-4 w-4" />
              HOME
            </Link>
          </Button>
          <div className="text-sm font-semibold">주문 완료</div>
          <div className="w-16" />
        </div>
      </header>

      <Suspense fallback={null}>
        <SuccessContent />
      </Suspense>
    </main>
  )
}
