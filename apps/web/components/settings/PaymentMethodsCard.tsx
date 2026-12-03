"use client"

import Link from "next/link"
import { useState } from "react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { toast } from "sonner"
import { Banknote, Smartphone, CreditCard, SplitSquareHorizontal, Loader2, Info, NotebookPen } from "lucide-react"
import { Switch } from "@/components/ui/switch"
import { useConfirm } from "@/components/ui/confirm-dialog"
import { paymentMethodsError, type AcceptedMethod, type PaymentMethodSettings } from "@pharmatrack/core"
import { PAY_KEYS } from "@/lib/payments/methods"

// Settings → Payments → "Ways to pay": which payment buttons every till shows.
// Owner only (the API enforces it). Each switch saves straight away.

const METHODS: { key: AcceptedMethod; label: string; icon: React.ElementType; blurb: string }[] = [
  { key: "cash", label: "Cash", icon: Banknote, blurb: "Notes and coins into the drawer. Counted at shift close." },
  { key: "mpesa", label: "M-Pesa", icon: Smartphone, blurb: "Till, Paybill or a prompt to the customer's phone." },
  { key: "card", label: "Card", icon: CreditCard, blurb: "Charged on your card terminal. The cashier can add the approval code." },
  { key: "split", label: "Split", icon: SplitSquareHorizontal, blurb: "Part cash, part M-Pesa, for one sale." },
  { key: "credit", label: "Credit", icon: NotebookPen, blurb: "Customer takes it now and pays later. Needs their name and phone; balances show on Debtors." },
]

async function json<T>(res: Response): Promise<T> {
  const body = (await res.json().catch(() => ({}))) as T & { error?: string }
  if (!res.ok) throw new Error(body.error ?? "Something went wrong")
  return body
}

/** Why a switch can't be flipped right now, or null. */
function blockedReason(m: PaymentMethodSettings, key: AcceptedMethod): string | null {
  if (key === "split" && !m.split && !(m.cash && m.mpesa)) return "Needs Cash and M-Pesa on"
  const onCount = [m.cash, m.mpesa, m.card].filter(Boolean).length
  if (key !== "split" && key !== "credit" && m[key] && onCount === 1) return "Keep at least one on"
  return null
}

export function PaymentMethodsCard() {
  const qc = useQueryClient()
  const confirm = useConfirm()
  const [saving, setSaving] = useState<AcceptedMethod | null>(null)
  const q = useQuery<{ methods: PaymentMethodSettings; can_edit: boolean }>({
    queryKey: ["payment-methods"],
    queryFn: async () => json(await fetch("/api/settings/payment-methods")),
  })
  const methods = q.data?.methods
  const canEdit = q.data?.can_edit ?? false

  async function toggle(key: AcceptedMethod, on: boolean) {
    if (!methods) return
    const next = { ...methods, [key]: on }
    // Split can't outlive the methods it's made of.
    if (!on && (key === "cash" || key === "mpesa")) next.split = false
    if (paymentMethodsError(next)) return
    if (key === "credit" && on) {
      const ok = await confirm(
        "Tills get a Credit button. The customer leaves with the medicine, and their name, phone and the amount go on the Debtors page until they pay. Only staff allowed to sell on credit (Settings → Roles & permissions) see it.",
        { title: "Allow sales on credit?", confirmLabel: "Allow credit", destructive: false },
      )
      if (!ok) return
    }
    if (key === "cash" && !on) {
      const ok = await confirm(
        "The Cash and Split buttons will disappear from every till, and shift close will only expect the opening float. Customers paying with cash will have to be turned away.",
        { title: "Stop accepting cash?", confirmLabel: "Stop accepting cash" },
      )
      if (!ok) return
    }
    setSaving(key)
    const before = methods
    qc.setQueryData(["payment-methods"], { methods: next, can_edit: canEdit })
    try {
      await json(await fetch("/api/settings/payment-methods", {
        method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(next),
      }))
      void qc.invalidateQueries({ queryKey: ["mpesaAvailable"] }) // tills pick it up
      const label = METHODS.find((m) => m.key === key)!.label
      toast.success(on ? `${label} is on. Tills show it on their next sale.` : `${label} is off.`)
    } catch (e) {
      qc.setQueryData(["payment-methods"], { methods: before, can_edit: canEdit })
      toast.error(e instanceof Error ? e.message : "Couldn't save")
    } finally {
      setSaving(null)
    }
  }

  return (
    <section className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] p-5 space-y-4" aria-labelledby="ways-to-pay">
      <div>
        <h2 id="ways-to-pay" className="text-[15px] font-bold">Ways to pay</h2>
        <p className="text-[13px] text-[var(--pt-text-secondary)] mt-0.5">
          Choose how your pharmacy takes money. Reports show the money taken through each one.
        </p>
      </div>

      {q.isLoading || !methods ? (
        <div className="grid gap-3 sm:grid-cols-2">
          {METHODS.map((m) => <div key={m.key} className="h-[88px] rounded-xl bg-[var(--pt-muted)] animate-pulse" />)}
        </div>
      ) : (
        <>
          <div className="grid gap-3 sm:grid-cols-2">
            {METHODS.map((m) => {
              const on = methods[m.key]
              const blocked = blockedReason(methods, m.key)
              const disabled = !canEdit || saving !== null || !!blocked
              const id = `pm-${m.key}`
              return (
                <label
                  key={m.key}
                  htmlFor={id}
                  className={`flex items-start gap-3 rounded-xl border p-4 transition-colors ${
                    on ? "border-[var(--pt-green)] bg-[var(--pt-green-50)]/60" : "border-[var(--pt-border)]"
                  } ${disabled ? "cursor-default" : "cursor-pointer hover:border-[var(--pt-text-tertiary)]"}`}
                >
                  <span className={`mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-lg ${
                    on ? "bg-[var(--pt-green)] text-white" : "bg-[var(--pt-muted-strong)] text-[var(--pt-text-secondary)]"
                  }`}>
                    <m.icon size={18} aria-hidden />
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="flex items-center gap-2 text-[14px] font-semibold">
                      {m.label}
                      {saving === m.key && <Loader2 size={13} className="animate-spin text-[var(--pt-text-tertiary)]" aria-label="Saving" />}
                    </span>
                    <span id={`${id}-d`} className="block text-[12px] text-[var(--pt-text-secondary)] mt-0.5">{m.blurb}</span>
                    {blocked && canEdit && <span className="block text-[11px] text-[var(--pt-text-tertiary)] mt-1">{blocked}</span>}
                    {m.key === "credit" && (
                      <Link href="/debtors" className="inline-block text-[12px] font-semibold text-[var(--pt-green-700)] hover:underline mt-1">Open Debtors</Link>
                    )}
                  </span>
                  <Switch id={id} checked={on} disabled={disabled} onCheckedChange={(v) => void toggle(m.key, v)} aria-describedby={`${id}-d`} />
                </label>
              )
            })}
          </div>

          {/* What the cashier will see */}
          <div className="rounded-xl bg-[var(--pt-muted)] p-4">
            <p id="pm-preview" className="text-[11px] font-bold uppercase tracking-wide text-[var(--pt-text-secondary)] mb-2.5">At the till</p>
            <div className="flex flex-wrap gap-2" aria-labelledby="pm-preview">
              {METHODS.filter((m) => methods[m.key]).map((m) => (
                <span key={m.key} className="inline-flex items-center gap-1.5 rounded-lg border border-[var(--pt-border)] bg-[var(--pt-surface)] px-3 py-2 text-[12px] font-bold">
                  <m.icon size={14} aria-hidden /> {m.label.toUpperCase()}
                  <kbd className="hidden sm:inline text-[10px] font-semibold text-[var(--pt-text-tertiary)]">{PAY_KEYS[m.key]}</kbd>
                </span>
              ))}
            </div>
          </div>

          {!canEdit && (
            <p className="flex items-center gap-1.5 text-[12px] text-[var(--pt-text-tertiary)]">
              <Info size={13} aria-hidden /> Only the pharmacy owner can change these.
            </p>
          )}
          <p className="text-[12px] text-[var(--pt-text-tertiary)]">
            Sales already taken, including ones saved offline, are kept as they were paid.
          </p>
        </>
      )}
    </section>
  )
}
