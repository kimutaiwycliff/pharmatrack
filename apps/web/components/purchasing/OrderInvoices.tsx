"use client"

import Link from "next/link"
import { useState } from "react"
import { AlertTriangle, ChevronRight, FileText, Loader2, Pencil } from "lucide-react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { formatKES } from "@/lib/store/cartStore"

// On a purchase order: the supplier's invoice number (known when ordering, or
// not) and every delivery invoiced against the order so far (ADR-025).

export interface OrderInvoice {
  id: string
  invoice_number: string | null
  invoice_date: string
  invoice_total: number | null
  lines_total: number | null
  difference: number | null
  line_count: number
  received_at: string
  received_by_name: string | null
}

const day = (d: string) =>
  new Date(`${d}T12:00:00+03:00`).toLocaleDateString("en-KE", { day: "numeric", month: "short", year: "numeric", timeZone: "Africa/Nairobi" })

export function OrderInvoices({ invoiceNumber, invoices, canEdit, onSave }: {
  invoiceNumber: string | null
  invoices: OrderInvoice[]
  canEdit: boolean
  onSave: (invoiceNumber: string | null) => Promise<void>
}) {
  const [editing, setEditing] = useState(false)
  const [value, setValue] = useState(invoiceNumber ?? "")
  const [saving, setSaving] = useState(false)

  async function save() {
    setSaving(true)
    try {
      await onSave(value.trim() || null)
      setEditing(false)
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="mt-4 bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)]">
      <div className="px-4 sm:px-5 py-3.5 flex flex-wrap items-center justify-between gap-3 border-b border-[var(--pt-border)]">
        <div className="min-w-0">
          <p className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">Supplier invoice no.</p>
          {editing ? (
            <div className="flex items-center gap-2 mt-1">
              <Input
                autoFocus
                value={value}
                onChange={(e) => setValue(e.target.value.slice(0, 80))}
                onKeyDown={(e) => { if (e.key === "Enter") void save(); if (e.key === "Escape") setEditing(false) }}
                placeholder="From the supplier's invoice or proforma"
                className="h-9 w-64 max-w-full font-mono"
              />
              <Button size="sm" onClick={() => void save()} disabled={saving} className="gap-1.5">
                {saving && <Loader2 size={13} className="animate-spin" />} Save
              </Button>
              <Button size="sm" variant="ghost" onClick={() => { setValue(invoiceNumber ?? ""); setEditing(false) }} disabled={saving}>Cancel</Button>
            </div>
          ) : (
            <p className="text-sm mt-0.5">
              {invoiceNumber
                ? <span className="font-mono font-semibold">{invoiceNumber}</span>
                : <span className="text-[var(--pt-text-secondary)]">Not known yet. You&apos;ll enter it when the delivery arrives.</span>}
            </p>
          )}
        </div>
        {canEdit && !editing && (
          <Button size="sm" variant="outline" onClick={() => setEditing(true)} className="gap-1.5">
            <Pencil size={13} /> {invoiceNumber ? "Change" : "Add"}
          </Button>
        )}
      </div>

      {invoices.length === 0 ? (
        <p className="px-4 sm:px-5 py-3.5 text-sm text-[var(--pt-text-secondary)]">No deliveries received against this order yet.</p>
      ) : (
        <div>
          <p className="px-4 sm:px-5 pt-3 text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">
            Deliveries · {invoices.length} invoice{invoices.length === 1 ? "" : "s"}
          </p>
          <ul className="divide-y divide-[var(--pt-border)]">
            {invoices.map((i) => (
              <li key={i.id}>
                <Link href={`/purchase-orders/invoices/${i.id}`} className="flex items-center gap-3 px-4 sm:px-5 py-3 hover:bg-[var(--pt-muted)]/60 transition-colors">
                  <FileText size={15} className="text-[var(--pt-text-tertiary)] shrink-0" />
                  <div className="min-w-0 flex-1">
                    <p className="text-sm">
                      <span className="font-mono font-semibold">{i.invoice_number ?? "No number"}</span>
                      <span className="text-[var(--pt-text-secondary)]"> · dated {day(i.invoice_date)} · {i.line_count} item{i.line_count === 1 ? "" : "s"}</span>
                    </p>
                    <p className="text-xs text-[var(--pt-text-tertiary)]">
                      Received {new Date(i.received_at).toLocaleString("en-KE", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", timeZone: "Africa/Nairobi" })}
                      {i.received_by_name ? ` by ${i.received_by_name}` : ""}
                    </p>
                  </div>
                  {i.difference != null && (
                    <span className="hidden sm:inline-flex items-center gap-1 text-[11px] font-semibold text-amber-800 dark:text-amber-200">
                      <AlertTriangle size={11} /> {formatKES(Math.abs(i.difference))} off
                    </span>
                  )}
                  {(i.invoice_total ?? i.lines_total) != null && (
                    <span className="text-sm font-semibold tabular-nums">{formatKES((i.invoice_total ?? i.lines_total)!)}</span>
                  )}
                  <ChevronRight size={15} className="text-[var(--pt-text-tertiary)] shrink-0" />
                </Link>
              </li>
            ))}
          </ul>
        </div>
      )}
    </div>
  )
}
