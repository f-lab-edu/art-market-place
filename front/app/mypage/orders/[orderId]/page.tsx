"use client"

import Link from "next/link"
import { useParams } from "next/navigation"
import { useCallback, useEffect, useState } from "react"
import { ArrowLeft, Home, Loader2, Package, XCircle } from "lucide-react"

import { Button } from "@/components/ui/button"
import { Badge } from "@/components/ui/badge"
import { Separator } from "@/components/ui/separator"
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog"
import { orderAPI } from "@/lib/api"
import type { Order, OrderStatus } from "@/lib/types"
import { useAuth } from "@/hooks/use-auth"

const formatPrice = (price: number) =>
  new Intl.NumberFormat("ko-KR", {
    style: "currency",
    currency: "KRW",
    maximumFractionDigits: 0,
  }).format(price)

const formatDateTime = (value: string | null) => {
  if (!value) {
    return "-"
  }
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

const STATUS_VIEW: Record<OrderStatus, StatusView> = {
  PENDING: { label: "결제 대기", variant: "secondary" },
  PAID: { label: "결제 완료", variant: "default" },
  CANCELED: { label: "주문 취소", variant: "outline" },
  REFUNDED: { label: "환불 완료", variant: "outline" },
  EXPIRED: { label: "예약 만료", variant: "destructive" },
}

// 취소 가능 상태: PENDING(→CANCELED) / PAID(→REFUNDED).
const isCancelable = (status: OrderStatus) => status === "PENDING" || status === "PAID"

export default function OrderDetailPage() {
  const params = useParams<{ orderId: string }>()
  const orderId = Number(params?.orderId)
  const { loading: authLoading, memberId, isSeller } = useAuth()

  const [order, setOrder] = useState<Order | null>(null)
  const [isLoading, setIsLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [canceling, setCanceling] = useState(false)

  const loadOrder = useCallback(async () => {
    if (memberId == null || !Number.isFinite(orderId)) {
      return
    }
    setIsLoading(true)
    setError(null)
    try {
      const detail = await orderAPI.get(memberId, orderId)
      setOrder(detail)
    } catch {
      setOrder(null)
      setError("주문을 불러오지 못했습니다.")
    } finally {
      setIsLoading(false)
    }
  }, [memberId, orderId])

  useEffect(() => {
    if (authLoading) {
      return
    }
    if (memberId == null) {
      setIsLoading(false)
      return
    }
    loadOrder()
  }, [authLoading, memberId, loadOrder])

  const handleCancel = async () => {
    if (memberId == null || order == null) {
      return
    }
    setCanceling(true)
    try {
      const updated = await orderAPI.cancel(memberId, order.id)
      setOrder(updated)
    } catch {
      // apiRequest가 사용자에게 alert로 안내한다.
    } finally {
      setCanceling(false)
    }
  }

  const statusView = order ? STATUS_VIEW[order.status] : null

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
            주문 상세
          </div>
          <Button asChild variant="ghost" size="sm" className="h-9 px-2.5">
            <Link href="/mypage/orders">
              <ArrowLeft className="h-4 w-4" />
              <span className="hidden sm:inline">주문 내역</span>
            </Link>
          </Button>
        </div>
      </header>

      <section className="mx-auto max-w-3xl px-4 py-6 sm:px-6">
        {authLoading || isLoading ? (
          <OrderDetailSkeleton />
        ) : memberId == null ? (
          <EmptyState
            title="로그인이 필요합니다"
            description="주문을 보려면 구매자로 로그인해 주세요."
            actionHref="/login"
            actionLabel="로그인"
          />
        ) : isSeller ? (
          <EmptyState
            title="조회할 수 없는 계정입니다"
            description="판매자 계정은 주문을 조회할 수 없습니다."
            actionHref="/"
            actionLabel="작품 둘러보기"
          />
        ) : error || order == null || statusView == null ? (
          <div className="space-y-4">
            <div className="rounded-md border border-destructive/30 bg-destructive/5 px-4 py-3 text-sm text-destructive">
              {error ?? "주문을 찾을 수 없습니다."}
            </div>
            <div className="flex gap-2">
              <Button variant="outline" onClick={loadOrder}>
                다시 시도
              </Button>
              <Button asChild variant="ghost">
                <Link href="/mypage/orders">주문 내역으로</Link>
              </Button>
            </div>
          </div>
        ) : (
          <div className="space-y-6">
            {/* 주문 헤더 */}
            <div className="space-y-2">
              <div className="flex items-center gap-2">
                <Badge variant={statusView.variant}>{statusView.label}</Badge>
                <span className="text-xs text-muted-foreground">
                  주문번호 {order.id}
                </span>
              </div>
              <p className="text-sm text-muted-foreground">
                주문일시 {formatDateTime(order.createdAt)}
              </p>
              {order.paidAt && (
                <p className="text-sm text-muted-foreground">
                  결제일시 {formatDateTime(order.paidAt)}
                </p>
              )}
              {order.status === "PENDING" && (
                <p className="text-sm text-muted-foreground">
                  예약 만료 {formatDateTime(order.reservationExpiresAt)}
                </p>
              )}
            </div>

            <Separator />

            {/* 배송지 스냅샷 */}
            <div className="space-y-2">
              <h2 className="text-sm font-semibold">배송지</h2>
              <div className="rounded-md border bg-background p-4 text-sm">
                <p className="font-semibold">
                  {order.recipientName} · {order.phoneNumber}
                </p>
                <p className="text-muted-foreground">
                  [{order.zipcode}] {order.address1}
                  {order.address2 ? ` ${order.address2}` : ""}
                </p>
              </div>
            </div>

            <Separator />

            {/* 주문 상품 */}
            <div className="space-y-3">
              <h2 className="text-sm font-semibold">주문 상품 ({order.items.length}점)</h2>
              <ul className="space-y-2">
                {order.items.map((item) => (
                  <li
                    key={item.id}
                    className="flex items-center justify-between gap-3 rounded-md border bg-background p-3"
                  >
                    <div className="min-w-0 flex-1">
                      <Link
                        href={`/products/${item.productId}`}
                        className="truncate text-sm font-semibold hover:underline"
                      >
                        {item.productName}
                      </Link>
                      {item.quantity > 1 && (
                        <p className="text-xs text-muted-foreground">수량 {item.quantity}개</p>
                      )}
                    </div>
                    <p className="shrink-0 text-sm font-semibold">{formatPrice(item.price)}</p>
                  </li>
                ))}
              </ul>
            </div>

            <Separator />

            {/* 금액 */}
            <div className="space-y-2 rounded-md border bg-muted/30 px-4 py-3">
              <div className="flex items-center justify-between text-sm text-muted-foreground">
                <span>상품 금액</span>
                <span>{formatPrice(order.totalAmount)}</span>
              </div>
              <div className="flex items-center justify-between text-base font-semibold">
                <span>총 결제 금액</span>
                <span>{formatPrice(order.totalAmount)}</span>
              </div>
            </div>

            {/* 취소 */}
            {isCancelable(order.status) && (
              <div className="flex justify-end">
                <AlertDialog>
                  <AlertDialogTrigger asChild>
                    <Button
                      variant="outline"
                      className="text-destructive hover:text-destructive"
                      disabled={canceling}
                    >
                      {canceling ? (
                        <Loader2 className="h-4 w-4 animate-spin" />
                      ) : (
                        <XCircle className="h-4 w-4" />
                      )}
                      주문 취소
                    </Button>
                  </AlertDialogTrigger>
                  <AlertDialogContent>
                    <AlertDialogHeader>
                      <AlertDialogTitle>주문을 취소할까요?</AlertDialogTitle>
                      <AlertDialogDescription>
                        {order.status === "PAID"
                          ? "결제가 환불되고 주문이 취소됩니다. 이 작업은 되돌릴 수 없습니다."
                          : "주문이 취소되고 상품 예약이 해제됩니다. 이 작업은 되돌릴 수 없습니다."}
                      </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                      <AlertDialogCancel>닫기</AlertDialogCancel>
                      <AlertDialogAction onClick={handleCancel}>주문 취소</AlertDialogAction>
                    </AlertDialogFooter>
                  </AlertDialogContent>
                </AlertDialog>
              </div>
            )}
          </div>
        )}
      </section>
    </main>
  )
}

function OrderDetailSkeleton() {
  return (
    <div className="space-y-4">
      <div className="h-9 animate-pulse rounded-md bg-muted" />
      <div className="h-24 animate-pulse rounded-md bg-muted" />
      <div className="h-28 animate-pulse rounded-md bg-muted" />
      <div className="h-16 animate-pulse rounded-md bg-muted" />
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
