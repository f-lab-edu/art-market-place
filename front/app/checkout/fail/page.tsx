"use client"

import Link from "next/link"
import { useSearchParams } from "next/navigation"
import { Suspense } from "react"
import { Home, XCircle } from "lucide-react"

import { Button } from "@/components/ui/button"

function FailContent() {
  const searchParams = useSearchParams()
  // 토스 failUrl 쿼리: code, message (orderId도 올 수 있으나 표시엔 불필요)
  const code = searchParams.get("code")
  const message = searchParams.get("message")

  return (
    <section className="mx-auto max-w-md px-4 py-16 sm:px-6">
      <div className="flex flex-col items-center gap-5 rounded-md border bg-muted/30 px-6 py-10 text-center">
        <XCircle className="h-14 w-14 text-destructive" />
        <div className="space-y-1">
          <p className="text-lg font-semibold">결제가 완료되지 않았습니다</p>
          <p className="text-sm text-muted-foreground">
            {message?.trim() || "결제가 취소되었거나 처리 중 문제가 발생했습니다."}
          </p>
          {code && (
            <p className="text-xs text-muted-foreground">오류 코드: {code}</p>
          )}
        </div>
        <div className="flex w-full flex-col gap-2 sm:flex-row">
          <Button asChild className="flex-1">
            <Link href="/cart">장바구니로</Link>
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

export default function CheckoutFailPage() {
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
          <div className="text-sm font-semibold">결제 실패</div>
          <div className="w-16" />
        </div>
      </header>

      <Suspense fallback={null}>
        <FailContent />
      </Suspense>
    </main>
  )
}
