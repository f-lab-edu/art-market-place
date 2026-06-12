"use client"

import Link from "next/link"
import { useCallback, useEffect, useState } from "react"
import { ArrowLeft, ChevronRight, Home, Package } from "lucide-react"

import { Button } from "@/components/ui/button"
import { Badge } from "@/components/ui/badge"
import { orderAPI } from "@/lib/api"
import type { Order, OrderStatus } from "@/lib/types"
import { useAuth } from "@/hooks/use-auth"

const formatPrice = (price: number) =>
  new Intl.NumberFormat("ko-KR", {
    style: "currency",
    currency: "KRW",
    maximumFractionDigits: 0,
  }).format(price)

const formatDate = (value: string) => {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return "-"
  }
  return new Intl.DateTimeFormat("ko-KR", {
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  }).format(date)
}

type StatusView = {
  label: string
  variant: "default" | "secondary" | "destructive" | "outline"
}

const ORDER_STATUS_VIEW: Record<OrderStatus, StatusView> = {
  PENDING: { label: "결제 대기", variant: "secondary" },
  PAID: { label: "결제 완료", variant: "default" },
  CANCELED: { label: "주문 취소", variant: "outline" },
  REFUNDED: { label: "환불 완료", variant: "outline" },
  EXPIRED: { label: "예약 만료", variant: "destructive" },
}

// 주문 요약 라벨: 첫 상품명 + 나머지 건수.
const summarizeItems = (order: Order): string => {
  if (order.items.length === 0) {
    return "상품 없음"
  }
  const first = order.items[0].productName
  if (order.items.length === 1) {
    return first
  }
  return `${first} 외 ${order.items.length - 1}건`
}

export default function OrdersPage() {
  const { loading: authLoading, memberId, isSeller } = useAuth()

  const [orders, setOrders] = useState<Order[]>([])
  const [isLoading, setIsLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  const loadOrders = useCallback(async () => {
    if (memberId == null) {
      return
    }
    setIsLoading(true)
    setError(null)
    try {
      // 백엔드가 최신순으로 반환한다고 가정하되, 안전하게 생성일 내림차순으로 한 번 더 정렬한다.
      const list = await orderAPI.list(memberId)
      const sorted = [...list].sort(
        (a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime()
      )
      setOrders(sorted)
    } catch {
      setOrders([])
      setError("주문 내역을 불러오지 못했습니다.")
    } finally {
      setIsLoading(false)
    }
  }, [memberId])

  useEffect(() => {
    if (authLoading) {
      return
    }
    if (memberId == null) {
      setIsLoading(false)
      return
    }
    loadOrders()
  }, [authLoading, memberId, loadOrders])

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
          <div className="flex items-center gap-2 text-sm font-semibold">
            <Package className="h-4 w-4" />
            주문 내역
          </div>
          <Button asChild variant="ghost" size="sm" className="h-9 px-2.5">
            <Link href="/mypage">
              <ArrowLeft className="h-4 w-4" />
              <span className="hidden sm:inline">마이페이지</span>
            </Link>
          </Button>
        </div>
      </header>

      <section className="mx-auto max-w-3xl px-4 py-6 sm:px-6">
        {authLoading || isLoading ? (
          <OrdersSkeleton />
        ) : memberId == null ? (
          <EmptyState
            title="로그인이 필요합니다"
            description="주문 내역을 보려면 구매자로 로그인해 주세요."
            actionHref="/login"
            actionLabel="로그인"
          />
        ) : isSeller ? (
          <EmptyState
            title="구매 내역이 없는 계정입니다"
            description="판매자 계정은 주문 내역을 가지지 않습니다."
            actionHref="/"
            actionLabel="작품 둘러보기"
          />
        ) : error ? (
          <div className="space-y-4">
            <div className="rounded-md border border-destructive/30 bg-destructive/5 px-4 py-3 text-sm text-destructive">
              {error}
            </div>
            <Button variant="outline" onClick={loadOrders}>
              다시 시도
            </Button>
          </div>
        ) : orders.length === 0 ? (
          <EmptyState
            title="주문 내역이 없습니다"
            description="마음에 드는 작품을 주문해 보세요."
            actionHref="/"
            actionLabel="작품 둘러보기"
          />
        ) : (
          <ul className="space-y-3">
            {orders.map((order) => {
              const statusView = ORDER_STATUS_VIEW[order.status]
              return (
                <li key={order.id}>
                  <Link
                    href={`/mypage/orders/${order.id}`}
                    className="flex items-center gap-3 rounded-md border bg-background p-4 transition-colors hover:bg-muted/50"
                  >
                    <div className="min-w-0 flex-1 space-y-1">
                      <div className="flex items-center gap-2">
                        <Badge variant={statusView.variant} className="shrink-0">
                          {statusView.label}
                        </Badge>
                        <span className="text-xs text-muted-foreground">
                          {formatDate(order.createdAt)}
                        </span>
                      </div>
                      <p className="truncate text-sm font-semibold">{summarizeItems(order)}</p>
                      <p className="text-sm text-muted-foreground">
                        주문번호 {order.id} · {formatPrice(order.totalAmount)}
                      </p>
                    </div>
                    <ChevronRight className="h-4 w-4 shrink-0 text-muted-foreground" />
                  </Link>
                </li>
              )
            })}
          </ul>
        )}
      </section>
    </main>
  )
}

function OrdersSkeleton() {
  return (
    <div className="space-y-3">
      {Array.from({ length: 4 }).map((_, index) => (
        <div key={index} className="h-24 animate-pulse rounded-md bg-muted" />
      ))}
    </div>
  )
}

function EmptyState({
  title,
  description,
  actionHref,
  actionLabel,
}: {
  title: string
  description: string
  actionHref: string
  actionLabel: string
}) {
  return (
    <div className="flex min-h-[320px] flex-col items-center justify-center gap-4 rounded-md border bg-muted/30 px-6 text-center">
      <Package className="h-10 w-10 text-muted-foreground" />
      <div className="space-y-1">
        <p className="text-base font-semibold">{title}</p>
        <p className="text-sm text-muted-foreground">{description}</p>
      </div>
      <Button asChild>
        <Link href={actionHref}>{actionLabel}</Link>
      </Button>
    </div>
  )
}
