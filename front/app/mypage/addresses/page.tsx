"use client"

import Link from "next/link"
import { useCallback, useEffect, useState } from "react"
import {
  ArrowLeft,
  Home,
  Loader2,
  MapPin,
  Pencil,
  Plus,
  Search,
  Star,
  Trash2,
} from "lucide-react"

import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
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
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog"
import { addressAPI, AddressOwnerRole } from "@/lib/api"
import type { Address, AddressCreateRequest } from "@/lib/types"
import { useAuth } from "@/hooks/use-auth"
import { openJusoPopup } from "@/lib/juso"

interface AddressForm {
  name: string
  recipientName: string
  phoneNumber: string
  zipcode: string
  address1: string
  address2: string
  isDefault: boolean
}

const emptyForm: AddressForm = {
  name: "",
  recipientName: "",
  phoneNumber: "",
  zipcode: "",
  address1: "",
  address2: "",
  isDefault: false,
}

const toForm = (address: Address): AddressForm => ({
  name: address.name ?? "",
  recipientName: address.recipientName,
  phoneNumber: address.phoneNumber,
  zipcode: address.zipcode,
  address1: address.address1,
  address2: address.address2 ?? "",
  isDefault: address.isDefault,
})

const toRequest = (form: AddressForm): AddressCreateRequest => ({
  name: form.name.trim() || null,
  recipientName: form.recipientName.trim(),
  phoneNumber: form.phoneNumber.trim(),
  zipcode: form.zipcode.trim(),
  address1: form.address1.trim(),
  address2: form.address2.trim() || null,
  isDefault: form.isDefault,
})

export default function AddressesPage() {
  const { loading: authLoading, memberId, isSeller } = useAuth()
  const role: AddressOwnerRole = isSeller ? "SELLER" : "BUYER"

  const [addresses, setAddresses] = useState<Address[]>([])
  const [isLoading, setIsLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  const [dialogOpen, setDialogOpen] = useState(false)
  const [editing, setEditing] = useState<Address | null>(null)
  const [form, setForm] = useState<AddressForm>(emptyForm)
  const [formError, setFormError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  const [pendingId, setPendingId] = useState<number | null>(null)

  const loadAddresses = useCallback(async () => {
    if (memberId == null) {
      return
    }
    setIsLoading(true)
    setError(null)
    try {
      const list = await addressAPI.list(role, memberId)
      setAddresses(list)
    } catch {
      setAddresses([])
      setError("배송지를 불러오지 못했습니다.")
    } finally {
      setIsLoading(false)
    }
  }, [memberId, role])

  useEffect(() => {
    if (authLoading) {
      return
    }
    if (memberId == null) {
      setIsLoading(false)
      return
    }
    loadAddresses()
  }, [authLoading, memberId, loadAddresses])

  const openCreate = () => {
    setEditing(null)
    setForm({ ...emptyForm, isDefault: addresses.length === 0 })
    setFormError(null)
    setDialogOpen(true)
  }

  const openEdit = (address: Address) => {
    setEditing(address)
    setForm(toForm(address))
    setFormError(null)
    setDialogOpen(true)
  }

  const handleFindAddress = () => {
    openJusoPopup((result) => {
      setForm((prev) => ({
        ...prev,
        zipcode: result.zipNo,
        address1: result.roadAddr,
        // 상세주소(address2)는 사용자가 직접 입력하므로 초기화한다.
        address2: "",
      }))
    })
  }

  const validate = (f: AddressForm): string | null => {
    if (!f.recipientName.trim()) return "수령인을 입력해 주세요."
    if (!f.phoneNumber.trim()) return "연락처를 입력해 주세요."
    if (!f.zipcode.trim() || !f.address1.trim()) return "주소찾기로 주소를 선택해 주세요."
    return null
  }

  const handleSubmit = async () => {
    if (memberId == null) {
      return
    }
    const message = validate(form)
    if (message) {
      setFormError(message)
      return
    }
    setFormError(null)
    setSubmitting(true)
    try {
      const request = toRequest(form)
      if (editing) {
        await addressAPI.update(role, memberId, editing.id, request)
      } else {
        await addressAPI.create(role, memberId, request)
      }
      setDialogOpen(false)
      await loadAddresses()
    } catch {
      // apiRequest 가 사용자에게 alert 로 안내한다.
    } finally {
      setSubmitting(false)
    }
  }

  const handleDelete = async (address: Address) => {
    if (memberId == null) {
      return
    }
    setPendingId(address.id)
    try {
      await addressAPI.remove(role, memberId, address.id)
      await loadAddresses()
    } catch {
      // apiRequest 가 사용자에게 alert 로 안내한다.
    } finally {
      setPendingId(null)
    }
  }

  const handleSetDefault = async (address: Address) => {
    if (memberId == null || address.isDefault) {
      return
    }
    setPendingId(address.id)
    try {
      await addressAPI.setDefault(role, memberId, address.id)
      await loadAddresses()
    } catch {
      // apiRequest 가 사용자에게 alert 로 안내한다.
    } finally {
      setPendingId(null)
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
            <MapPin className="h-4 w-4" />
            배송지 관리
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
          <AddressSkeleton />
        ) : memberId == null ? (
          <EmptyState
            title="로그인이 필요합니다"
            description="배송지를 관리하려면 로그인해 주세요."
            actionHref="/login"
            actionLabel="로그인"
          />
        ) : error ? (
          <div className="space-y-4">
            <div className="rounded-md border border-destructive/30 bg-destructive/5 px-4 py-3 text-sm text-destructive">
              {error}
            </div>
            <Button variant="outline" onClick={loadAddresses}>
              다시 시도
            </Button>
          </div>
        ) : (
          <div className="space-y-4">
            <div className="flex items-center justify-between">
              <p className="text-sm text-muted-foreground">
                총 {addresses.length}개의 배송지
              </p>
              <Button size="sm" onClick={openCreate}>
                <Plus className="h-4 w-4" />
                배송지 추가
              </Button>
            </div>

            {addresses.length === 0 ? (
              <EmptyState
                title="등록된 배송지가 없습니다"
                description="새 배송지를 추가해 주세요."
                onAction={openCreate}
                actionLabel="배송지 추가"
              />
            ) : (
              <ul className="space-y-3">
                {addresses.map((address) => (
                  <li
                    key={address.id}
                    className="rounded-md border bg-background p-4"
                  >
                    <div className="flex items-start justify-between gap-3">
                      <div className="min-w-0 space-y-1">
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
                    </div>

                    <Separator className="my-3" />

                    <div className="flex flex-wrap items-center gap-2">
                      {!address.isDefault && (
                        <Button
                          variant="outline"
                          size="sm"
                          disabled={pendingId === address.id}
                          onClick={() => handleSetDefault(address)}
                        >
                          {pendingId === address.id ? (
                            <Loader2 className="h-4 w-4 animate-spin" />
                          ) : (
                            <Star className="h-4 w-4" />
                          )}
                          기본으로 설정
                        </Button>
                      )}
                      <Button
                        variant="outline"
                        size="sm"
                        onClick={() => openEdit(address)}
                      >
                        <Pencil className="h-4 w-4" />
                        수정
                      </Button>

                      <AlertDialog>
                        <AlertDialogTrigger asChild>
                          <Button
                            variant="ghost"
                            size="sm"
                            className="text-muted-foreground hover:text-destructive"
                            disabled={pendingId === address.id}
                          >
                            {pendingId === address.id ? (
                              <Loader2 className="h-4 w-4 animate-spin" />
                            ) : (
                              <Trash2 className="h-4 w-4" />
                            )}
                            삭제
                          </Button>
                        </AlertDialogTrigger>
                        <AlertDialogContent>
                          <AlertDialogHeader>
                            <AlertDialogTitle>배송지를 삭제할까요?</AlertDialogTitle>
                            <AlertDialogDescription>
                              {address.isDefault
                                ? "기본 배송지를 삭제하면 남은 배송지 중 가장 최근 것이 기본으로 지정됩니다. 이 작업은 되돌릴 수 없습니다."
                                : "이 배송지가 삭제됩니다. 이 작업은 되돌릴 수 없습니다."}
                            </AlertDialogDescription>
                          </AlertDialogHeader>
                          <AlertDialogFooter>
                            <AlertDialogCancel>취소</AlertDialogCancel>
                            <AlertDialogAction onClick={() => handleDelete(address)}>
                              삭제
                            </AlertDialogAction>
                          </AlertDialogFooter>
                        </AlertDialogContent>
                      </AlertDialog>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </div>
        )}
      </section>

      <Dialog open={dialogOpen} onOpenChange={setDialogOpen}>
        <DialogContent className="sm:max-w-md">
          <DialogHeader>
            <DialogTitle>{editing ? "배송지 수정" : "배송지 추가"}</DialogTitle>
            <DialogDescription>
              수령인과 연락처를 입력하고 주소찾기로 주소를 선택해 주세요.
            </DialogDescription>
          </DialogHeader>

          <div className="space-y-4">
            <div className="space-y-1.5">
              <Label htmlFor="addr-name">배송지 별칭 (선택)</Label>
              <Input
                id="addr-name"
                placeholder="예: 집, 회사"
                value={form.name}
                onChange={(e) => setForm({ ...form, name: e.target.value })}
              />
            </div>

            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1.5">
                <Label htmlFor="addr-recipient">수령인</Label>
                <Input
                  id="addr-recipient"
                  value={form.recipientName}
                  onChange={(e) =>
                    setForm({ ...form, recipientName: e.target.value })
                  }
                />
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="addr-phone">연락처</Label>
                <Input
                  id="addr-phone"
                  placeholder="010-0000-0000"
                  value={form.phoneNumber}
                  onChange={(e) =>
                    setForm({ ...form, phoneNumber: e.target.value })
                  }
                />
              </div>
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="addr-zipcode">우편번호</Label>
              <div className="flex gap-2">
                <Input
                  id="addr-zipcode"
                  readOnly
                  placeholder="주소찾기로 선택"
                  value={form.zipcode}
                  className="flex-1"
                />
                <Button type="button" variant="outline" onClick={handleFindAddress}>
                  <Search className="h-4 w-4" />
                  주소찾기
                </Button>
              </div>
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="addr-address1">도로명 주소</Label>
              <Input
                id="addr-address1"
                readOnly
                placeholder="주소찾기로 선택"
                value={form.address1}
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="addr-address2">상세주소 (선택)</Label>
              <Input
                id="addr-address2"
                placeholder="동/호수 등 상세주소"
                value={form.address2}
                onChange={(e) => setForm({ ...form, address2: e.target.value })}
              />
            </div>

            <label className="flex items-center gap-2 text-sm">
              <input
                type="checkbox"
                className="h-4 w-4 rounded border-input"
                checked={form.isDefault}
                disabled={editing?.isDefault}
                onChange={(e) =>
                  setForm({ ...form, isDefault: e.target.checked })
                }
              />
              기본 배송지로 설정
            </label>

            {formError && (
              <p className="text-sm text-destructive">{formError}</p>
            )}
          </div>

          <DialogFooter>
            <Button
              variant="outline"
              onClick={() => setDialogOpen(false)}
              disabled={submitting}
            >
              취소
            </Button>
            <Button onClick={handleSubmit} disabled={submitting}>
              {submitting && <Loader2 className="h-4 w-4 animate-spin" />}
              {editing ? "수정" : "추가"}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </main>
  )
}

function AddressSkeleton() {
  return (
    <div className="space-y-3">
      <div className="h-9 animate-pulse rounded-md bg-muted" />
      {Array.from({ length: 3 }).map((_, index) => (
        <div key={index} className="h-32 animate-pulse rounded-md bg-muted" />
      ))}
    </div>
  )
}

function EmptyState({
  title,
  description,
  actionHref,
  actionLabel,
  onAction,
}: {
  title: string
  description: string
  actionLabel: string
  actionHref?: string
  onAction?: () => void
}) {
  return (
    <div className="flex min-h-[320px] flex-col items-center justify-center gap-4 rounded-md border bg-muted/30 px-6 text-center">
      <MapPin className="h-10 w-10 text-muted-foreground" />
      <div className="space-y-1">
        <p className="text-base font-semibold">{title}</p>
        <p className="text-sm text-muted-foreground">{description}</p>
      </div>
      {actionHref ? (
        <Button asChild>
          <Link href={actionHref}>{actionLabel}</Link>
        </Button>
      ) : (
        <Button onClick={onAction}>{actionLabel}</Button>
      )}
    </div>
  )
}
