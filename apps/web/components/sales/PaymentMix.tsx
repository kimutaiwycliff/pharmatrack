"use client"

import { formatKES } from "@/lib/store/cartStore"
import { CHANNEL_META, type ChannelKey } from "@/lib/payments/methods"

export type PaymentMixValues = Partial<Record<ChannelKey, number>>

const ORDER: ChannelKey[] = ["cash", "mpesa", "card", "credit", "unallocated"]

/** Cash and M-Pesa always show (they're how every pharmacy takes money today);
 *  Card, On credit and "Not recorded" only when there's money in them. */
function visibleRows(values: PaymentMixValues) {
  return ORDER
    .filter((k) => k === "cash" || k === "mpesa" || (values[k] ?? 0) > 0)
    .map((k) => ({ key: k, value: values[k] ?? 0, ...CHANNEL_META[k] }))
}

const pct = (v: number, total: number) => (total > 0 ? (v / total) * 100 : 0)
const pctLabel = (p: number) => (p > 0 && p < 1 ? "<1%" : `${Math.round(p)}%`)

/**
 * Where the money came in: one stacked bar (share by method) over a legend of
 * amounts. Amounts are KES numbers as the report APIs return them.
 */
export function PaymentMix({ values, title = "Payments received", className = "" }: { values: PaymentMixValues; title?: string; className?: string }) {
  const rows = visibleRows(values)
  const total = rows.reduce((s, r) => s + r.value, 0)
  const summary = rows.map((r) => `${r.label} ${pctLabel(pct(r.value, total))}`).join(", ")

  return (
    <section className={`bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] p-5 ${className}`} aria-label={title}>
      <div className="flex items-baseline justify-between gap-3 mb-3">
        <h3 className="text-[14px] font-bold">{title}</h3>
        <span className="text-[13px] font-semibold tabular-nums">{formatKES(total)}</span>
      </div>

      <div
        role="img"
        aria-label={total > 0 ? `Share of money by payment method: ${summary}` : "No payments in this period"}
        className="flex h-2.5 w-full gap-0.5 overflow-hidden rounded-full bg-[var(--pt-muted-strong)]"
      >
        {/* flex-grow by amount (basis 0) so the 2px gaps never overflow the bar */}
        {total > 0 && rows.filter((r) => r.value > 0).map((r) => (
          <div key={r.key} className="h-full basis-0 transition-[flex-grow] duration-500 ease-out" style={{ flexGrow: r.value, background: r.color }} />
        ))}
      </div>

      <ul className="mt-4 grid grid-cols-2 sm:grid-cols-[repeat(auto-fit,minmax(9rem,1fr))] gap-x-4 gap-y-3">
        {rows.map((r) => (
          <li key={r.key} className="min-w-0">
            <div className="flex items-center gap-1.5 text-[12px] text-[var(--pt-text-secondary)] font-medium">
              <span className="h-2 w-2 rounded-full shrink-0" style={{ background: r.color }} aria-hidden />
              <span className="truncate">{r.label}</span>
              <span className="ml-auto tabular-nums text-[var(--pt-text-tertiary)]">{pctLabel(pct(r.value, total))}</span>
            </div>
            <p className="text-[16px] font-bold tabular-nums mt-0.5 truncate">{formatKES(r.value)}</p>
          </li>
        ))}
      </ul>

      {(values.unallocated ?? 0) > 0 && (
        <p className="mt-3 text-[11px] text-[var(--pt-text-tertiary)]">
          “Not recorded” is older split sales saved without a cash/M-Pesa breakdown.
        </p>
      )}
    </section>
  )
}
