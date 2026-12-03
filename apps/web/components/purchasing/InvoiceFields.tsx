"use client"

import { AlertTriangle, CheckCircle2, FileText } from "lucide-react"
import { Input } from "@/components/ui/input"
import { formatKES } from "@/lib/store/cartStore"

// The supplier invoice details typed off the paper invoice when a delivery
// arrives (ADR-025). Used by Receive stock and by receiving a purchase order.

export interface InvoiceDraft {
  invoice_number: string
  invoice_date: string
  /** As printed on the invoice; "" = not entered. */
  invoice_total: string
  notes: string
}

export const nairobiToday = () => new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Nairobi" }).format(new Date())

export function emptyInvoice(number = ""): InvoiceDraft {
  return { invoice_number: number, invoice_date: nairobiToday(), invoice_total: "", notes: "" }
}

/** What's wrong with the invoice details, or null when they can be sent. */
export function invoiceProblem(d: InvoiceDraft): string | null {
  if (!d.invoice_number.trim()) return "Enter the supplier's invoice number"
  if (!d.invoice_date) return "Enter the invoice date"
  if (d.invoice_date > nairobiToday()) return "The invoice date can't be in the future"
  if (d.invoice_total !== "" && !(Number(d.invoice_total) >= 0)) return "Check the invoice total"
  return null
}

export function invoicePayload(d: InvoiceDraft) {
  return {
    invoice_number: d.invoice_number.trim(),
    invoice_date: d.invoice_date,
    invoice_total: d.invoice_total === "" ? null : Number(d.invoice_total),
    notes: d.notes.trim() || null,
  }
}

export function InvoiceFields({ value, onChange, linesTotal, showTotal, showErrors, compact = false }: {
  value: InvoiceDraft
  onChange: (next: InvoiceDraft) => void
  /** Sum of the lines' costs (KES), to compare with the printed total. */
  linesTotal: number | null
  /** Hide money for staff who can't see costs. */
  showTotal: boolean
  showErrors?: boolean
  compact?: boolean
}) {
  const set = (patch: Partial<InvoiceDraft>) => onChange({ ...value, ...patch })
  const numberMissing = showErrors && !value.invoice_number.trim()
  const future = !!value.invoice_date && value.invoice_date > nairobiToday()
  const printed = value.invoice_total === "" ? null : Number(value.invoice_total)
  const diffCents = printed != null && linesTotal != null ? Math.round(printed * 100) - Math.round(linesTotal * 100) : null
  const label = "block text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide mb-1"

  return (
    <div className={compact ? "space-y-3" : "space-y-3"}>
      {!compact && (
        <p className="flex items-center gap-1.5 text-xs font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
          <FileText size={13} /> Supplier invoice
        </p>
      )}
      <div className={`grid gap-3 ${showTotal ? "grid-cols-2 sm:grid-cols-3" : "grid-cols-2"}`}>
        <div className="col-span-2 sm:col-span-1">
          <label htmlFor="inv-number" className={label}>Invoice no. <span className="text-[var(--pt-red)]">*</span></label>
          <Input
            id="inv-number"
            value={value.invoice_number}
            onChange={(e) => set({ invoice_number: e.target.value.slice(0, 80) })}
            placeholder="e.g. INV-20431"
            aria-invalid={numberMissing}
            className={`h-10 font-mono ${numberMissing ? "border-[var(--pt-red)]" : ""}`}
          />
          {numberMissing && <p className="text-[11px] text-[var(--pt-red)] mt-1">Copy it from the supplier&apos;s invoice</p>}
        </div>
        <div>
          <label htmlFor="inv-date" className={label}>Invoice date</label>
          <Input
            id="inv-date"
            type="date"
            max={nairobiToday()}
            value={value.invoice_date}
            onChange={(e) => set({ invoice_date: e.target.value })}
            aria-invalid={future}
            className={`h-10 ${future ? "border-[var(--pt-red)]" : ""}`}
          />
        </div>
        {showTotal && (
          <div>
            <label htmlFor="inv-total" className={label}>Total on invoice (KSh)</label>
            <Input
              id="inv-total"
              type="number"
              min={0}
              step="0.01"
              inputMode="decimal"
              value={value.invoice_total}
              onChange={(e) => set({ invoice_total: e.target.value })}
              placeholder="Optional"
              className="h-10 tabular-nums"
            />
          </div>
        )}
      </div>
      {showTotal && diffCents != null && (
        diffCents === 0 ? (
          <p className="text-xs text-[var(--pt-green-700)] flex items-center gap-1.5">
            <CheckCircle2 size={13} /> Matches the items: {formatKES(linesTotal!)}
          </p>
        ) : (
          <p className="text-xs text-amber-700 dark:text-amber-300 flex items-start gap-1.5">
            <AlertTriangle size={13} className="mt-0.5 shrink-0" />
            <span>
              The items add up to <span className="font-semibold tabular-nums">{formatKES(linesTotal!)}</span>, which is{" "}
              <span className="font-semibold tabular-nums">{formatKES(Math.abs(diffCents) / 100)}</span>{" "}
              {diffCents > 0 ? "less" : "more"} than the invoice. Check the quantities and costs, or save it and it will be flagged for review.
            </span>
          </p>
        )
      )}
    </div>
  )
}

/** The server's answer when the supplier already has an invoice with this number. */
export interface DuplicateInvoiceBody {
  code?: string
  error?: string
  existing?: { id: string; invoice_number: string | null; invoice_date: string; received_at: string }
}

export function duplicateMessage(body: DuplicateInvoiceBody): string {
  const e = body.existing
  const when = e ? new Date(e.received_at).toLocaleDateString("en-KE", { day: "numeric", month: "short", year: "numeric", timeZone: "Africa/Nairobi" }) : null
  return `Invoice ${e?.invoice_number ?? ""} from this supplier was already received${when ? ` on ${when}` : ""}. Receiving it again adds the stock a second time.\n\nOnly continue if this is a different invoice that happens to have the same number.`
}
