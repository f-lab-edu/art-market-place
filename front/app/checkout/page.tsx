"use client"

import Link from "next/link"
import { useRouter, useSearchParams } from "next/navigation"
import { Suspense, useCallback, useEffect, useMemo, useRef, useState } from "react"
import { ArrowLeft, CreditCard, Home, Loader2, MapPin, Star } from "lucide-react"
import type { TossPaymentsWidgets } from "@tosspayments/tosspayments-sdk"

import { Button } from "@/components/ui/button"
import { Badge } from "@/components/ui/badge"
import { Separator } from "@/components/ui/separator"
import { addressAPI, cartAPI, orderAPI, productAPI } from "@/lib/api"
import type { Address, Order, ProductSummary } from "@/lib/types"
import { useAuth } from "@/hooks/use-auth"
import { buildCustomerKey, initTossWidgets, rememberOrderMapping } from "@/lib/toss"

const formatPrice = (price: number) =>
  new Intl.NumberFormat("ko-KR", {
    style: "currency",
    currency: "KRW",
    maximumFractionDigits: 0,
  }).format(price)

// 체크아웃 항목 — 카트 모드는 여러 건, 바로주문 모드는 1건.
interface CheckoutItem {
  productId: number
  product: ProductSummary | null
}

export default function CheckoutPage() {
  return (
    <Suspense fallback={null}>
      <CheckoutContent />
    </Suspense>
  )
}

function CheckoutContent() {
  const router = useRouter()
  const searchParams = useSearchParams()
  const { loading: authLoading, memberId, isSeller } = useAuth()

  // ?productId 있으면 바로주문 모드(해당 상품 1건), 없으면 장바구니 모드.
  const productIdParam = searchParams.get("productId")
  const directProductId = productIdParam != null ? Number(productIdParam) : null
  const isDirect = directProductId != null && Number.isFinite(directProductId)

  const [items, setItems] = useState<CheckoutItem[]>([])
  const [addresses, setAddresses] = useState<Address[]>([])
  const [selectedAddressId, setSelectedAddressId] = useState<number | null>(null)
  const [isLoading, setIsLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  // 토스 결제위젯: 결제수단 UI가 렌더되어야 requestPayment를 호출할 수 있다.
  const widgetsRef = useRef<TossPaymentsWidgets | null>(null)
  const [widgetReady, setWidgetReady] = useState(false)
  const [widgetError, setWidgetError] = useState(false)

  const load = useCallback(async () => {
    if (memberId == null) {
      return
    }
    setIsLoading(true)
    setError(null)
    try {
      // 배송지 목록 + 주문 항목을 함께 로드한다.
      const [addressList, checkoutItems] = await Promise.all([
        addressAPI.list("BUYER", memberId),
        loadItems(isDirect, directProductId, memberId),
      ])
      setAddresses(addressList)
      // 기본배송지 우선 선택, 없으면 첫 번째.
      const preferred =
        addressList.find((a) => a.isDefault)?.id ?? addressList[0]?.id ?? null
      setSelectedAddressId(preferred)
      setItems(checkoutItems)
    } catch {
      setItems([])
      setAddresses([])
      setError("주문 정보를 불러오지 못했습니다.")
    } finally {
      setIsLoading(false)
    }
  }, [memberId, isDirect, directProductId])

  useEffect(() => {
    if (authLoading) {
      return
    }
    if (memberId == null) {
      setIsLoading(false)
      return
    }
    load()
  }, [authLoading, memberId, load])

  const totalPrice = useMemo(
    () => items.reduce((sum, item) => sum + (item.product?.price ?? 0), 0),
    [items]
  )

  const selectedAddress = useMemo(
    () => addresses.find((a) => a.id === selectedAddressId) ?? null,
    [addresses, selectedAddressId]
  )

  // 항목/금액이 준비되면 토스 결제위젯(결제수단 + 약관 UI)을 한 번 렌더한다.
  const canRenderWidget =
    !authLoading && !isLoading && !error && memberId != null && !isSeller && items.length > 0

  useEffect(() => {
    if (!canRenderWidget || memberId == null || totalPrice <= 0) {
      return
    }
    if (widgetsRef.current != null) {
      // 이미 렌더됨 → 금액만 갱신.
      void widgetsRef.current.setAmount({ currency: "KRW", value: totalPrice })
      return
    }
    let cancelled = false
    ;(async () => {
      try {
        const widgets = await initTossWidgets(buildCustomerKey(memberId))
        if (cancelled) {
          return
        }
        await widgets.setAmount({ currency: "KRW", value: totalPrice })
        await Promise.all([
          widgets.renderPaymentMethods({ selector: "#toss-payment-methods" }),
          widgets.renderAgreement({ selector: "#toss-agreement" }),
        ])
        if (cancelled) {
          return
        }
        widgetsRef.current = widgets
        setWidgetReady(true)
      } catch {
        if (!cancelled) {
          setWidgetError(true)
        }
      }
    })()
    return () => {
      cancelled = true
    }
    // totalPrice는 위 분기에서 setAmount로 반영하므로 의존성에서 제외(최초 1회 렌더).
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [canRenderWidget, memberId])

  const handlePay = async () => {
    const widgets = widgetsRef.current
    if (
      memberId == null ||
      selectedAddressId == null ||
      items.length === 0 ||
      widgets == null
    ) {
      return
    }
    setSubmitting(true)
    try {
      // 1) 주문 생성 (서버가 금액 계산, 상품 RESERVED, tossOrderId 발급)
      const order: Order = isDirect
        ? await orderAPI.createDirect(memberId, directProductId as number, selectedAddressId)
        : await orderAPI.createFromCart(memberId, selectedAddressId)

      // 토스 successUrl은 우리 PK가 아닌 tossOrderId를 돌려주므로,
      // {tossOrderId → 우리 orderId(PK)} 매핑을 저장해 success 페이지에서 복원한다.
      rememberOrderMapping(order.tossOrderId, order.id)

      // 위젯에 표시한 금액과 서버가 확정한 금액이 일치하도록 동기화.
      await widgets.setAmount({ currency: "KRW", value: order.totalAmount })

      const orderName =
        items.length > 1
          ? `${items[0].product?.name ?? "작품"} 외 ${items.length - 1}건`
          : items[0].product?.name ?? "작품 주문"
      const origin = window.location.origin

      // 2) 토스 결제위젯으로 결제 요청(redirect 방식).
      //    성공 시 successUrl?paymentKey&orderId&amount, 실패 시 failUrl?code&message로 이동.
      await widgets.requestPayment({
        orderId: order.tossOrderId,
        orderName,
        successUrl: `${origin}/checkout/success`,
        failUrl: `${origin}/checkout/fail`,
        customerName: order.recipientName,
      })
      // redirect 방식은 페이지가 이동하므로 이후 코드는 실행되지 않는다.
    } catch {
      // 주문 생성 실패는 apiRequest가 alert로 안내. 결제 요청 취소/실패는 위젯이 안내.
      setSubmitting(false)
    }
  }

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
            <CreditCard className="h-4 w-4" />
            주문/결제
          </div>
          <Button asChild variant="ghost" size="sm" className="h-9 px-2.5">
            <Link href={isDirect ? `/products/${directProductId}` : "/cart"}>
              <ArrowLeft className="h-4 w-4" />
              <span className="hidden sm:inline">돌아가기</span>
            </Link>
          </Button>
        </div>
      </header>

      <section className="mx-auto max-w-3xl px-4 py-6 sm:px-6">
        {authLoading || isLoading ? (
          <CheckoutSkeleton />
        ) : memberId == null ? (
          <EmptyState
            title="로그인이 필요합니다"
            description="주문하려면 구매자로 로그인해 주세요."
            actionHref="/login"
            actionLabel="로그인"
          />
        ) : isSeller ? (
          <EmptyState
            title="구매할 수 없는 계정입니다"
            description="판매자 계정은 주문할 수 없습니다."
            actionHref="/"
            actionLabel="작품 둘러보기"
          />
        ) : error ? (
          <div className="space-y-4">
            <div className="rounded-md border border-destructive/30 bg-destructive/5 px-4 py-3 text-sm text-destructive">
              {error}
            </div>
            <Button variant="outline" onClick={load}>
              다시 시도
            </Button>
          </div>
        ) : items.length === 0 ? (
          <EmptyState
            title="주문할 상품이 없습니다"
            description={isDirect ? "상품을 찾을 수 없습니다." : "장바구니가 비어있습니다."}
            actionHref={isDirect ? "/" : "/cart"}
            actionLabel={isDirect ? "작품 둘러보기" : "장바구니로"}
          />
        ) : (
          <div className="space-y-6">
            {/* 배송지 선택 */}
            <div className="space-y-3">
              <div className="flex items-center justify-between">
                <h2 className="flex items-center gap-2 text-sm font-semibold">
                  <MapPin className="h-4 w-4" />
                  배송지
                </h2>
                <Button asChild variant="ghost" size="sm" className="h-8 px-2 text-xs">
                  <Link href="/mypage/addresses">배송지 관리</Link>
                </Button>
              </div>

              {addresses.length === 0 ? (
                <div className="flex flex-col items-center justify-center gap-3 rounded-md border bg-muted/30 px-6 py-8 text-center">
                  <p className="text-sm text-muted-foreground">
                    등록된 배송지가 없습니다. 배송지를 먼저 추가해 주세요.
                  </p>
                  <Button asChild size="sm">
                    <Link href="/mypage/addresses">배송지 추가</Link>
                  </Button>
                </div>
              ) : (
                <ul className="space-y-2">
                  {addresses.map((address) => {
                    const selected = address.id === selectedAddressId
                    return (
                      <li key={address.id}>
                        <button
                          type="button"
                          onClick={() => setSelectedAddressId(address.id)}
                          className={`flex w-full items-start gap-3 rounded-md border p-4 text-left transition-colors ${
                            selected
                              ? "border-primary bg-primary/5"
                              : "bg-background hover:bg-muted/50"
                          }`}
                        >
                          <span
                            className={`mt-1 flex h-4 w-4 shrink-0 items-center justify-center rounded-full border ${
                              selected ? "border-primary" : "border-muted-foreground/40"
                            }`}
                          >
                            {selected && <span className="h-2 w-2 rounded-full bg-primary" />}
                          </span>
                          <div className="min-w-0 flex-1 space-y-1">
                            <div className="flex items-center gap-2">
                              <span className="truncate text-sm font-semibold">
                                {address.name?.trim() || "배송지"}
                              </span>
                              {address.isDefault && (
                                <Badge variant="default" className="shrink-0">
                                  <Star className="mr-1 h-3 w-3" />
                                  기본
                                </Badge>
                              )}
                            </div>
                            <p className="text-sm">
                              {address.recipientName} · {address.phoneNumber}
                            </p>
                            <p className="text-sm text-muted-foreground">
                              [{address.zipcode}] {address.address1}
                              {address.address2 ? ` ${address.address2}` : ""}
                            </p>
                          </div>
                        </button>
                      </li>
                    )
                  })}
                </ul>
              )}
            </div>

            <Separator />

            {/* 주문 항목 */}
            <div className="space-y-3">
              <h2 className="text-sm font-semibold">
                주문 상품 {isDirect ? "(바로 주문)" : `(${items.length}점)`}
              </h2>
              <ul className="space-y-3">
                {items.map((item) => (
                  <li key={item.productId} className="flex gap-3 rounded-md border bg-background p-3">
                    <div className="h-24 w-20 shrink-0 overflow-hidden rounded-md bg-muted">
                      {item.product?.thumbnailImageUrls?.[0] ?? item.product?.mainImageUrl ? (
                        <img
                          src={item.product?.thumbnailImageUrls?.[0] ?? item.product?.mainImageUrl ?? ""}
                          alt={item.product?.name ?? "상품 이미지"}
                          className="h-full w-full object-cover"
                          loading="lazy"
                        />
                      ) : (
                        <div className="flex h-full items-center justify-center text-center text-[11px] text-muted-foreground">
                          이미지 없음
                        </div>
                      )}
                    </div>
                    <div className="flex min-w-0 flex-1 flex-col justify-between">
                      <div className="min-w-0">
                        <p className="truncate text-sm font-semibold">
                          {item.product?.name ?? `상품 #${item.productId}`}
                        </p>
                        <p className="truncate text-xs text-muted-foreground">
                          {item.product?.artist ?? "작가 미상"}
                        </p>
                      </div>
                      <p className="text-sm font-semibold">
                        {item.product ? formatPrice(item.product.price) : "-"}
                      </p>
                    </div>
                  </li>
                ))}
              </ul>
            </div>

            <Separator />

            {/* 금액 */}
            <div className="space-y-2 rounded-md border bg-muted/30 px-4 py-3">
              <div className="flex items-center justify-between text-sm text-muted-foreground">
                <span>상품 금액</span>
                <span>{formatPrice(totalPrice)}</span>
              </div>
              <div className="flex items-center justify-between text-base font-semibold">
                <span>총 결제 금액</span>
                <span>{formatPrice(totalPrice)}</span>
              </div>
            </div>

            <Separator />

            {/* 토스 결제위젯: 결제수단 + 약관 UI */}
            <div className="space-y-2">
              <h2 className="text-sm font-semibold">결제수단</h2>
              {widgetError ? (
                <div className="rounded-md border border-destructive/30 bg-destructive/5 px-4 py-3 text-sm text-destructive">
                  결제 모듈을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.
                </div>
              ) : (
                <>
                  <div id="toss-payment-methods" />
                  <div id="toss-agreement" />
                  {!widgetReady && (
                    <div className="flex items-center justify-center gap-2 rounded-md border bg-muted/30 px-4 py-6 text-sm text-muted-foreground">
                      <Loader2 className="h-4 w-4 animate-spin" />
                      결제 수단을 불러오는 중...
                    </div>
                  )}
                </>
              )}
            </div>

            <Button
              className="h-12 w-full text-base"
              disabled={
                submitting ||
                selectedAddressId == null ||
                items.length === 0 ||
                !widgetReady ||
                widgetError
              }
              onClick={handlePay}
            >
              {submitting ? (
                <Loader2 className="h-5 w-5 animate-spin" />
              ) : (
                <CreditCard className="h-5 w-5" />
              )}
              {formatPrice(totalPrice)} 결제하기
            </Button>

            {selectedAddress == null && (
              <p className="text-center text-xs text-muted-foreground">
                배송지를 선택해 주세요.
              </p>
            )}
          </div>
        )}
      </section>
    </main>
  )
}

// 주문 항목 로드: 바로주문은 단일 상품, 카트모드는 현재 활성 카트 항목.
async function loadItems(
  isDirect: boolean,
  directProductId: number | null,
  buyerId: number
): Promise<CheckoutItem[]> {
  if (isDirect && directProductId != null) {
    const product = await productAPI.getProduct(directProductId)
    return [{ productId: directProductId, product }]
  }
  const cart = await cartAPI.getCart(buyerId)
  return Promise.all(
    cart.products.map(async (cartProduct): Promise<CheckoutItem> => {
      try {
        const product = await productAPI.getProduct(cartProduct.productId)
        return { productId: cartProduct.productId, product }
      } catch {
        return { productId: cartProduct.productId, product: null }
      }
    })
  )
}

function CheckoutSkeleton() {
  return (
    <div className="space-y-4">
      <div className="h-9 animate-pulse rounded-md bg-muted" />
      <div className="h-24 animate-pulse rounded-md bg-muted" />
      <div className="h-28 animate-pulse rounded-md bg-muted" />
      <div className="h-16 animate-pulse rounded-md bg-muted" />
      <div className="h-12 animate-pulse rounded-md bg-muted" />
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
      <CreditCard className="h-10 w-10 text-muted-foreground" />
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
