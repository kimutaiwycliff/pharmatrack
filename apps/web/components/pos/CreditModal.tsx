"use client"

import { useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { Loader2, NotebookPen } from "lucide-react"
import { keMobileError, normalizeKePhone } from "@pharmatrack/core"
import { Dialog, DialogContent } from "@/components/ui/dialog"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { formatKES } from "@/lib/store/cartStore"

// Sale on credit (ADR-026): the customer takes the goods now and pays later.
// Needs their name and a real Kenyan mobile number, so the debt can be chased.
// Online, a known number fills in the name and shows what they already owe.

interface Known { customer: { id: string; full_name: string } | null; balance: number }

export function CreditModal({ open, total, submitting, online, onClose, onConfirm }: {
  open: boolean
  total: number
  submitting?: boolean
  online: boolean
  onClose: () => void
  onConfirm: (customerName: string, customerPhone: string) => void
}) {
  // Until the cashier types a name, a known customer's name is used.
  const [typedName, setTypedName] = useState<string | null>(null)
  const [phone, setPhone] = useState("")
  const [touched, setTouched] = useState(false)

  const phoneError = keMobileError(phone)
  const e164 = phoneError ? null : normalizeKePhone(phone)

  // A valid number: who is it, and what do they owe already?
  const lookup = useQuery<Known | null>({
    queryKey: ["debtorLookup", e164],
    enabled: !!e164 && online,
    queryFn: async () => {
      const r = await fetch(`/api/debtors/lookup?phone=${encodeURIComponent(e164!)}`)
      return r.ok ? ((await r.json()) as Known) : null
    },
    staleTime: 30_000,
    retry: false,
  })
  const known = e164 && online ? lookup.data ?? null : null
  const looking = !!e164 && online && lookup.isFetching
  const name = typedName ?? known?.customer?.full_name ?? ""
  const nameError = name.trim().length < 2 ? "Enter the customer's name" : null

  const ok = !phoneError && !nameError
  function submit() {
    setTouched(true)
    if (ok && !submitting) onConfirm(name.trim(), e164!)
  }

  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()}>
      <DialogContent showCloseButton={false} className="max-w-[420px] p-0 gap-0 overflow-hidden rounded-2xl">
        <div className="flex items-center gap-3 px-6 py-5 border-b border-[var(--pt-border)]">
          <div className="w-9 h-9 rounded-lg bg-amber-50 dark:bg-amber-500/15 flex items-center justify-center text-amber-600 dark:text-amber-300"><NotebookPen size={18} /></div>
          <div>
            <h2 className="text-lg font-bold leading-tight">Sell on credit</h2>
            <p className="text-xs text-[var(--pt-text-secondary)]">The customer pays later. No money is taken now.</p>
          </div>
        </div>
        <form className="p-6 space-y-4" onSubmit={(e) => { e.preventDefault(); submit() }}>
          <div className="text-center">
            <div className="text-sm text-[var(--pt-text-secondary)]">Customer will owe</div>
            <div className="text-3xl font-bold tabular-nums">{formatKES(total)}</div>
          </div>

          <label className="block text-sm font-medium">
            Phone number
            <Input
              value={phone}
              onChange={(e) => setPhone(e.target.value.slice(0, 20))}
              onBlur={() => phone && setTouched(true)}
              autoFocus
              inputMode="tel"
              autoComplete="off"
              placeholder="0712 345 678"
              aria-invalid={touched && !!phoneError}
              className={`mt-1.5 h-11 text-base tabular-nums ${touched && phoneError ? "border-[var(--pt-red)]" : ""}`}
            />
            {touched && phoneError ? (
              <span className="mt-1.5 block text-xs font-normal text-[var(--pt-red)]">{phoneError}</span>
            ) : (
              <span className="mt-1.5 block text-xs font-normal text-[var(--pt-text-tertiary)]">
                A Safaricom, Airtel or Telkom mobile. You&apos;ll use it to follow up the payment.
              </span>
            )}
          </label>

          <label className="block text-sm font-medium">
            Customer name
            <Input
              value={name}
              onChange={(e) => setTypedName(e.target.value.slice(0, 120))}
              autoComplete="off"
              placeholder="Full name"
              aria-invalid={touched && !!nameError}
              className={`mt-1.5 h-11 ${touched && nameError ? "border-[var(--pt-red)]" : ""}`}
            />
            {touched && nameError && <span className="mt-1.5 block text-xs font-normal text-[var(--pt-red)]">{nameError}</span>}
          </label>

          {looking && (
            <p className="text-xs text-[var(--pt-text-secondary)] flex items-center gap-1.5"><Loader2 size={12} className="animate-spin" /> Checking this number…</p>
          )}
          {known?.customer && (
            <div className={`rounded-lg px-3 py-2.5 text-sm ${known.balance > 0
              ? "bg-amber-50 text-amber-900 border border-amber-200 dark:bg-amber-500/10 dark:text-amber-100 dark:border-amber-500/30"
              : "bg-[var(--pt-muted)] text-[var(--pt-text-secondary)]"}`}>
              {known.balance > 0 ? (
                <>
                  <span className="font-semibold">{known.customer.full_name}</span> already owes{" "}
                  <span className="font-semibold tabular-nums">{formatKES(known.balance)}</span>. After this sale:{" "}
                  <span className="font-semibold tabular-nums">{formatKES(known.balance + total)}</span>.
                </>
              ) : (
                <>Existing customer: <span className="font-semibold">{known.customer.full_name}</span>. Owes nothing now.</>
              )}
            </div>
          )}
          {!online && (
            <p className="text-xs text-[var(--pt-text-tertiary)]">Offline: the debt is recorded when this till syncs.</p>
          )}

          <div className="grid grid-cols-2 gap-2">
            <Button type="button" variant="outline" onClick={onClose}>Cancel</Button>
            <Button type="submit" disabled={submitting || (touched && !ok)}>
              {submitting && <Loader2 size={14} className="animate-spin" />} Record credit sale
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  )
}
