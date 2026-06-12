"use client"

import { useMemo, useState } from "react"
import { ChevronLeft, ChevronRight } from "lucide-react"

import { Button } from "@/components/ui/button"
import type { ProductSummary } from "@/lib/types"

// 상단 왼쪽 이미지 갤러리.
// 메인 이미지 + 썸네일들을 한 배열로 합쳐 좌우 화살표/썸네일 클릭으로 표시 이미지를 전환한다.
export function ProductImageGallery({ product }: { product: ProductSummary }) {
  const images = useMemo(() => {
    const all = [product.mainImageUrl, ...(product.thumbnailImageUrls ?? [])].filter(
      (url): url is string => !!url
    )
    // 중복 URL 제거(메인이 썸네일에 또 들어있을 수 있다)
    return Array.from(new Set(all))
  }, [product.mainImageUrl, product.thumbnailImageUrls])

  const [index, setIndex] = useState(0)
  const current = images[index]
  const hasMultiple = images.length > 1

  const go = (delta: number) => {
    setIndex((prev) => (prev + delta + images.length) % images.length)
  }

  return (
    <div className="space-y-3">
      <div className="relative aspect-square overflow-hidden rounded-md border bg-muted">
        {current ? (
          <img
            src={current}
            alt={`${product.name || "상품"} 이미지 ${index + 1}`}
            className="h-full w-full object-cover"
          />
        ) : (
          <div className="flex h-full items-center justify-center text-sm text-muted-foreground">
            이미지 없음
          </div>
        )}

        {hasMultiple && (
          <>
            <Button
              type="button"
              variant="secondary"
              size="icon"
              className="absolute left-2 top-1/2 h-9 w-9 -translate-y-1/2 rounded-full opacity-90"
              onClick={() => go(-1)}
              aria-label="이전 이미지"
            >
              <ChevronLeft className="h-5 w-5" />
            </Button>
            <Button
              type="button"
              variant="secondary"
              size="icon"
              className="absolute right-2 top-1/2 h-9 w-9 -translate-y-1/2 rounded-full opacity-90"
              onClick={() => go(1)}
              aria-label="다음 이미지"
            >
              <ChevronRight className="h-5 w-5" />
            </Button>
            <div className="absolute bottom-2 right-2 rounded-full bg-black/60 px-2 py-0.5 text-xs font-medium text-white tabular-nums">
              {index + 1} / {images.length}
            </div>
          </>
        )}
      </div>

      {hasMultiple && (
        <div className="flex gap-2 overflow-x-auto pb-1">
          {images.map((url, i) => (
            <button
              key={url}
              type="button"
              onClick={() => setIndex(i)}
              aria-label={`이미지 ${i + 1} 보기`}
              className={`h-16 w-16 shrink-0 overflow-hidden rounded-md border-2 transition ${
                i === index ? "border-primary" : "border-transparent opacity-70 hover:opacity-100"
              }`}
            >
              <img src={url} alt="" className="h-full w-full object-cover" loading="lazy" />
            </button>
          ))}
        </div>
      )}
    </div>
  )
}
