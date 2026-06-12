"use client"

import Link from "next/link"
import { ArrowLeft, ChevronRight, Home, MapPin, Package, ShoppingCart, User } from "lucide-react"

import { Button } from "@/components/ui/button"
import { useAuth } from "@/hooks/use-auth"

interface HubLink {
  href: string
  title: string
  description: string
  icon: typeof MapPin
}

const LINKS: HubLink[] = [
  {
    href: "/mypage/orders",
    title: "주문 내역",
    description: "주문/결제 내역과 배송 상태를 확인합니다.",
    icon: Package,
  },
  {
    href: "/mypage/addresses",
    title: "배송지 관리",
    description: "배송지를 추가하고 기본 배송지를 지정합니다.",
    icon: MapPin,
  },
  {
    href: "/cart",
    title: "장바구니",
    description: "담아둔 작품을 확인합니다.",
    icon: ShoppingCart,
  },
]

export default function MyPage() {
  const { loading, memberId } = useAuth()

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
            <User className="h-4 w-4" />
            마이페이지
          </div>
          <Button asChild variant="ghost" size="sm" className="h-9 px-2.5">
            <Link href="/">
              <ArrowLeft className="h-4 w-4" />
              <span className="hidden sm:inline">돌아가기</span>
            </Link>
          </Button>
        </div>
      </header>

      <section className="mx-auto max-w-3xl px-4 py-6 sm:px-6">
        {!loading && memberId == null ? (
          <div className="flex min-h-[320px] flex-col items-center justify-center gap-4 rounded-md border bg-muted/30 px-6 text-center">
            <User className="h-10 w-10 text-muted-foreground" />
            <div className="space-y-1">
              <p className="text-base font-semibold">로그인이 필요합니다</p>
              <p className="text-sm text-muted-foreground">
                마이페이지를 보려면 로그인해 주세요.
              </p>
            </div>
            <Button asChild>
              <Link href="/login">로그인</Link>
            </Button>
          </div>
        ) : (
          <ul className="space-y-3">
            {LINKS.map((link) => {
              const Icon = link.icon
              return (
                <li key={link.href}>
                  <Link
                    href={link.href}
                    className="flex items-center gap-3 rounded-md border bg-background p-4 transition-colors hover:bg-muted/50"
                  >
                    <Icon className="h-5 w-5 shrink-0 text-muted-foreground" />
                    <div className="min-w-0 flex-1">
                      <p className="text-sm font-semibold">{link.title}</p>
                      <p className="text-sm text-muted-foreground">{link.description}</p>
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
