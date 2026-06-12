"use client"

import Link from "next/link"
import { useParams } from "next/navigation"
import { useCallback, useEffect, useState } from "react"
import { ArrowLeft, Home, ShoppingCart } from "lucide-react"

import { Button } from "@/components/ui/button"
import { ProductDetailSections } from "@/components/products/product-detail-sections"
import { ProductImageGallery } from "@/components/products/product-image-gallery"
import { ProductPurchasePanel } from "@/components/products/product-purchase-panel"
import { productAPI } from "@/lib/api"
import type { ProductSummary } from "@/lib/types"

export default function ProductDetailPage() {
  const params = useParams<{ productId: string }>()
  const productId = Number(params.productId)

  const [product, setProduct] = useState<ProductSummary | null>(null)
  const [isLoading, setIsLoading] = useState(true)
  const [notFound, setNotFound] = useState(false)

  const load = useCallback(async () => {
    if (!Number.isFinite(productId) || productId <= 0) {
      setNotFound(true)
      setIsLoading(false)
      return
    }
    setIsLoading(true)
    setNotFound(false)
    try {
      const next = await productAPI.getProduct(productId)
      setProduct(next)
    } catch {
      setProduct(null)
      setNotFound(true)
    } finally {
      setIsLoading(false)
    }
  }, [productId])

  useEffect(() => {
    load()
  }, [load])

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
          <Button asChild variant="ghost" size="sm" className="h-9 px-2.5">
            <Link href="/cart">
              <ShoppingCart className="h-4 w-4" />
              <span className="hidden sm:inline">장바구니</span>
            </Link>
          </Button>
        </div>
      </header>

      <section className="mx-auto max-w-5xl px-4 py-6 sm:px-6">
        {isLoading ? (
          <DetailSkeleton />
        ) : notFound || !product ? (
          <NotFoundState />
        ) : (
          <div className="space-y-12">
            <div className="grid gap-6 md:grid-cols-2">
              <ProductImageGallery product={product} />
              <ProductPurchasePanel product={product} />
            </div>
            <ProductDetailSections product={product} />
          </div>
        )}
      </section>
    </main>
  )
}

function DetailSkeleton() {
  return (
    <div className="grid gap-6 md:grid-cols-2">
      <div className="aspect-square animate-pulse rounded-md bg-muted" />
      <div className="space-y-4">
        <div className="h-6 w-24 animate-pulse rounded-md bg-muted" />
        <div className="h-8 w-3/4 animate-pulse rounded-md bg-muted" />
        <div className="h-10 w-1/2 animate-pulse rounded-md bg-muted" />
        <div className="h-12 w-full animate-pulse rounded-md bg-muted" />
        <div className="h-12 w-full animate-pulse rounded-md bg-muted" />
      </div>
    </div>
  )
}

function NotFoundState() {
  return (
    <div className="flex min-h-[320px] flex-col items-center justify-center gap-4 rounded-md border bg-muted/30 px-6 text-center">
      <div className="space-y-1">
        <p className="text-base font-semibold">상품을 찾을 수 없습니다</p>
        <p className="text-sm text-muted-foreground">삭제되었거나 존재하지 않는 상품입니다.</p>
      </div>
      <Button asChild>
        <Link href="/">작품 둘러보기</Link>
      </Button>
    </div>
  )
}
