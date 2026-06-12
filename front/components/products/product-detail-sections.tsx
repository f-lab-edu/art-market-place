"use client"

import { Table, TableBody, TableCell, TableRow } from "@/components/ui/table"
import type { ProductSummary } from "@/lib/types"

// 하단 스크롤 섹션: 상세 이미지 → 상세 설명 → 분류 표.
export function ProductDetailSections({ product }: { product: ProductSummary }) {
  const detailImages = product.detailImageUrls ?? []
  const classification: Array<{ label: string; value: string | null }> = [
    { label: "높이", value: product.height },
    { label: "너비", value: product.width },
    { label: "형태", value: product.shape },
    { label: "재질", value: product.material },
    { label: "태그", value: product.tags?.length ? product.tags.join(", ") : null },
  ]

  return (
    <div className="space-y-10">
      {detailImages.length > 0 && (
        <section className="space-y-4">
          <h2 className="text-lg font-semibold">상세 이미지</h2>
          <div className="space-y-4">
            {detailImages.map((url, i) => (
              <img
                key={url}
                src={url}
                alt={`${product.name || "상품"} 상세 이미지 ${i + 1}`}
                className="w-full rounded-md border"
                loading="lazy"
              />
            ))}
          </div>
        </section>
      )}

      <section className="space-y-4">
        <h2 className="text-lg font-semibold">상세 설명</h2>
        {product.description ? (
          <p className="whitespace-pre-wrap text-sm leading-relaxed text-muted-foreground">
            {product.description}
          </p>
        ) : (
          <p className="text-sm text-muted-foreground">등록된 설명이 없습니다.</p>
        )}
      </section>

      <section className="space-y-4">
        <h2 className="text-lg font-semibold">분류</h2>
        <div className="overflow-hidden rounded-md border">
          <Table>
            <TableBody>
              {classification.map((row) => (
                <TableRow key={row.label}>
                  <TableCell className="w-28 bg-muted/40 font-medium text-foreground">
                    {row.label}
                  </TableCell>
                  <TableCell className="text-muted-foreground">{row.value ?? "-"}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      </section>
    </div>
  )
}
