"use client"

import Link from "next/link"
import { useSearchParams } from "next/navigation"
import { Suspense } from "react"
import { CheckCircle2, Home } from "lucide-react"

import { Button } from "@/components/ui/button"

function SuccessContent() {
  const searchParams = useSearchParams()
  const orderIdParam = searchParams.get("orderId")
  const orderId = orderIdParam != null ? Number(orderIdParam) : null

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
          {orderId != null && Number.isFinite(orderId) ? (
            <Button asChild className="flex-1">
              <Link href={`/mypage/orders/${orderId}`}>주문 상세 보기</Link>
            </Button>
          ) : null}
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
