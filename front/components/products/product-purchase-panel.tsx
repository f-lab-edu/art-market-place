"use client"

import { useState } from "react"
import { useRouter } from "next/navigation"
import { Check, Loader2, ShoppingCart, Zap } from "lucide-react"

import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Separator } from "@/components/ui/separator"
import { cartAPI, guestCartAPI } from "@/lib/api"
import { useAuth } from "@/hooks/use-auth"
import type { ProductSummary } from "@/lib/types"

const formatPrice = (price: number) =>
  new Intl.NumberFormat("ko-KR", {
    style: "currency",
    currency: "KRW",
    maximumFractionDigits: 0,
  }).format(price)

type StatusView = { label: string; variant: "default" | "secondary" | "destructive" | "outline" }

const STATUS_VIEW: Record<ProductSummary["status"], StatusView> = {
  ACTIVE: { label: "구매 가능", variant: "default" },
  RESERVED: { label: "예약 중 (다른 구매자)", variant: "destructive" },
  IMAGE_PENDING: { label: "판매 준비 중", variant: "secondary" },
  IMAGE_FAILED: { label: "판매 준비 중", variant: "secondary" },
}

// 상단 오른쪽 구매 카드. 담기/바로구매 동작을 직접 처리한다.
// 로그인 회원(비-판매자)은 회원 카트, 비로그인은 게스트 카트로 담는다. 판매자는 구매할 수 없다.
export function ProductPurchasePanel({ product }: { product: ProductSummary }) {
  const router = useRouter()
  const { isAuthenticated, isSeller, memberId } = useAuth()
  const [pending, setPending] = useState<null | "add" | "buy">(null)
  const [added, setAdded] = useState(false)

  const statusView = STATUS_VIEW[product.status]
  const available = product.status === "ACTIVE"
  const sellerBlocked = isAuthenticated && isSeller

  const addToCart = async () => {
    if (isAuthenticated) {
      if (memberId == null) {
        throw new Error("회원 정보를 확인할 수 없습니다.")
      }
      await cartAPI.addProduct(memberId, product.productId)
    } else {
      await guestCartAPI.addProduct(product.productId)
    }
  }

  const handleAdd = async () => {
    if (!available || pending || sellerBlocked) {
      return
    }
    setPending("add")
    try {
      await addToCart()
      setAdded(true)
      window.setTimeout(() => setAdded(false), 1500)
    } catch {
      // apiRequest가 사용자에게 alert로 안내한다.
    } finally {
      setPending(null)
    }
  }

  const handleBuyNow = async () => {
    if (!available || pending || sellerBlocked) {
      return
    }
    setPending("buy")
    try {
      await addToCart()
      router.push("/cart")
    } catch {
      // apiRequest가 사용자에게 alert로 안내한다.
    } finally {
      setPending(null)
    }
  }

  return (
    <div className="space-y-5 rounded-md border bg-background p-5">
      <div className="space-y-2">
        <Badge variant={statusView.variant}>{statusView.label}</Badge>
        <h1 className="text-2xl font-semibold leading-tight">{product.name || "상품명 없음"}</h1>
        <p className="text-sm text-muted-foreground">{product.artist ?? "작가 미상"}</p>
      </div>

      <Separator />

      <p className="text-3xl font-bold">{formatPrice(product.price)}</p>

      {product.tags?.length > 0 && (
        <div className="flex flex-wrap gap-1.5">
          {product.tags.map((tag) => (
            <span
              key={tag}
              className="inline-flex items-center rounded-md bg-secondary px-2 py-0.5 text-xs text-secondary-foreground"
            >
              {tag}
            </span>
          ))}
        </div>
      )}

      <div className="space-y-2">
        <Button
          className="h-12 w-full text-base"
          disabled={!available || pending !== null || sellerBlocked}
          onClick={handleBuyNow}
        >
          {pending === "buy" ? (
            <Loader2 className="h-5 w-5 animate-spin" />
          ) : (
            <Zap className="h-5 w-5" />
          )}
          바로 구매하기
        </Button>
        <Button
          variant={added ? "secondary" : "outline"}
          className="h-12 w-full text-base"
          disabled={!available || pending !== null || sellerBlocked}
          onClick={handleAdd}
        >
          {pending === "add" ? (
            <Loader2 className="h-5 w-5 animate-spin" />
          ) : added ? (
            <Check className="h-5 w-5" />
          ) : (
            <ShoppingCart className="h-5 w-5" />
          )}
          {added ? "장바구니에 담음" : "장바구니 담기"}
        </Button>
      </div>

      {sellerBlocked ? (
        <p className="text-center text-xs text-muted-foreground">판매자 계정은 구매할 수 없습니다.</p>
      ) : !available ? (
        <p className="text-center text-xs text-muted-foreground">
          현재 구매할 수 없는 상품입니다.
        </p>
      ) : !isAuthenticated ? (
        <p className="text-center text-xs text-muted-foreground">
          비회원으로 담을 수 있어요. 로그인하면 장바구니가 계정에 보관됩니다.
        </p>
      ) : null}
    </div>
  )
}
