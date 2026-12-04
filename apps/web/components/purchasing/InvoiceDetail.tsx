"use client"

import Link from "next/link"
import { useState } from "react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { toast } from "sonner"
import { AlertTriangle, ArrowLeft, CheckCircle2, FileText, History, Loader2, Pencil } from "lucide-react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog"
import { useConfirm } from "@/components/ui/confirm-dialog"
import { LoadError } from "@/components/LoadError"
import { formatKES } from "@/lib/store/cartStore"
import { useCan } from "@/lib/store/sessionStore"
import { invoiceFlags } from "@/components/purchasing/InvoicesList"
import { duplicateMessage, nairobiToday, type DuplicateInvoiceBody } from "@/components/purchasing/InvoiceFields"
import type { InvoiceDetail as Detail, InvoiceTrailEntry } from "@/lib/purchasing/invoiceQueries"

// One supplier invoice (ADR-025): what came in on it, the totals check,
// where each batch's stock has gone since, and every change made to it.

const day = (d: string) =>
  new Date(`${d}T12:00:00+03:00`).toLocaleDateString("en-KE", { day: "numeric", month: "short", year: "numeric", timeZone: "Africa/Nairobi" })
const at = (iso: string) =>
  new Date(iso).toLocaleString("en-KE", { day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit", timeZone: "Africa/Nairobi" })

const FIELD_LABEL: Record<string, string> = {
  invoice_number: "invoice number", invoice_date: "invoice date", invoice_total: "invoice total", notes: "notes",
  batch_number: "batch number", expiry_date: "expiry", cost_price: "cost",
}

function describe(t: InvoiceTrailEntry): { title: string; lines: string[] } {
  const diff = (t.diff ?? {}) as Record<string, unknown>
  const changes = (diff.changes ?? {}) as Record<string, { from: unknown; to: unknown }>
  const changeLines = Object.entries(changes).map(([k, v]) => `${FIELD_LABEL[k] ?? k}: ${v.from ?? "—"} → ${v.to ?? "—"}`)
  switch (t.action) {
    case "supplier_invoice.receive":
      return {
        title: "Received and added to stock",
        lines: [
          diff.purchase_order ? `Against ${String(diff.purchase_order)}` : "Received without a purchase order",
          ...(diff.duplicate_confirmed ? ["Confirmed as a different invoice with the same number"] : []),
        ],
      }
    case "supplier_invoice.edit":
      return { title: "Invoice details corrected", lines: changeLines }
    case "batch.edit":
      return { title: `Batch ${String(diff.batch_number ?? "")} edited`, lines: changeLines }
    default:
      return { title: t.action, lines: changeLines }
  }
}

function EditDialog({ invoice, open, onOpenChange }: { invoice: Detail; open: boolean; onOpenChange: (v: boolean) => void }) {
  const qc = useQueryClient()
  const confirm = useConfirm()
  const canSeeCost = useCan("cost.view")
  const [number, setNumber] = useState(invoice.invoice_number ?? "")
  const [date, setDate] = useState(invoice.invoice_date)
  const [total, setTotal] = useState(invoice.invoice_total == null ? "" : String(invoice.invoice_total))
  const [notes, setNotes] = useState(invoice.notes ?? "")
  const [saving, setSaving] = useState(false)

  async function save(confirmDuplicate = false) {
    if (!number.trim()) { toast.error("Enter the invoice number"); return }
    if (date > nairobiToday()) { toast.error("The invoice date can't be in the future"); return }
    setSaving(true)
    try {
      const body: Record<string, unknown> = { invoice_number: number.trim(), invoice_date: date, notes: notes.trim() || null }
      if (canSeeCost) body.invoice_total = total === "" ? null : Number(total)
      if (confirmDuplicate) body.confirm_duplicate = true
      const res = await fetch(`/api/supplier-invoices/${invoice.id}`, {
        method: "PATCH", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
      })
      const json = (await res.json().catch(() => ({}))) as { error?: string } & DuplicateInvoiceBody
      if (res.status === 409 && json.code === "duplicate_invoice") {
        setSaving(false)
        if (await confirm(duplicateMessage(json), { title: "Same invoice number again?", confirmLabel: "Use it anyway", cancelLabel: "Go back" })) await save(true)
        return
      }
      if (!res.ok) throw new Error(json.error ?? "Couldn't save")
      toast.success("Invoice details saved")
      void qc.invalidateQueries({ queryKey: ["supplier-invoice", invoice.id] })
      void qc.invalidateQueries({ queryKey: ["supplier-invoices"] })
      onOpenChange(false)
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "Couldn't save")
    } finally {
      setSaving(false)
    }
  }

  const label = "block text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide mb-1"
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-md">
        <DialogHeader>
          <DialogTitle>Correct invoice details</DialogTitle>
        </DialogHeader>
        <p className="text-xs text-[var(--pt-text-secondary)] -mt-1">
          Fix what was typed from the paper invoice. Items can&apos;t change here: a wrong quantity is a stock adjustment. Every change is kept in the history below.
        </p>
        <div className="space-y-3">
          <div>
            <label htmlFor="edit-inv-number" className={label}>Invoice no.</label>
            <Input id="edit-inv-number" value={number} onChange={(e) => setNumber(e.target.value.slice(0, 80))} className="font-mono" />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label htmlFor="edit-inv-date" className={label}>Invoice date</label>
              <Input id="edit-inv-date" type="date" max={nairobiToday()} value={date} onChange={(e) => setDate(e.target.value)} />
            </div>
            {canSeeCost && (
              <div>
                <label htmlFor="edit-inv-total" className={label}>Total on invoice</label>
                <Input id="edit-inv-total" type="number" min={0} step="0.01" value={total} onChange={(e) => setTotal(e.target.value)} placeholder="Not entered" className="tabular-nums" />
              </div>
            )}
          </div>
          <div>
            <label htmlFor="edit-inv-notes" className={label}>Notes</label>
            <Input id="edit-inv-notes" value={notes} onChange={(e) => setNotes(e.target.value.slice(0, 500))} placeholder="Optional" />
          </div>
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)} disabled={saving}>Cancel</Button>
          <Button onClick={() => void save()} disabled={saving} className="gap-2">
            {saving && <Loader2 size={14} className="animate-spin" />} Save
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

export function InvoiceDetail({ id }: { id: string }) {
  const canManage = useCan("purchasing.manage")
  const canAdjust = useCan("stock.adjust")
  const canEdit = canManage || canAdjust
  const [editing, setEditing] = useState(false)
  const { data, isLoading, isError, refetch } = useQuery<{ invoice: Detail }>({
    queryKey: ["supplier-invoice", id],
    queryFn: async () => {
      const res = await fetch(`/api/supplier-invoices/${id}`)
      if (!res.ok) throw new Error(res.status === 404 ? "Invoice not found" : "Failed to load the invoice")
      return res.json() as Promise<{ invoice: Detail }>
    },
  })
  const inv = data?.invoice

  const back = (
    <Link href="/purchase-orders?tab=invoices" className="inline-flex items-center gap-1.5 text-xs font-semibold text-[var(--pt-text-secondary)] hover:text-[var(--pt-text)] mb-3">
      <ArrowLeft size={13} /> Supplier invoices
    </Link>
  )
  if (isError) return <div>{back}<LoadError what="this invoice" onRetry={() => void refetch()} /></div>
  if (isLoading || !inv) {
    return (
      <div>{back}
        <div className="flex items-center gap-2 text-sm text-[var(--pt-text-tertiary)] py-16 justify-center">
          <Loader2 size={15} className="animate-spin" /> Loading invoice…
        </div>
      </div>
    )
  }

  const flags = invoiceFlags(inv)
  const units = inv.items.reduce((s, i) => s + i.quantity, 0)

  return (
    <div className="max-w-5xl">
      {back}
      <div className="flex flex-wrap items-start justify-between gap-3 mb-5">
        <div className="min-w-0">
          <p className="text-xs font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)] flex items-center gap-1.5">
            <FileText size={12} /> Supplier invoice
          </p>
          <h1 className="text-2xl font-bold tracking-tight mt-0.5 font-mono break-all">{inv.invoice_number ?? "No invoice number"}</h1>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-0.5">{inv.supplier_name ?? "No supplier recorded"}</p>
          {flags.length > 0 && (
            <div className="flex flex-wrap gap-1.5 mt-2">
              {flags.map((f) => (
                <span key={f} className="inline-flex items-center gap-1 rounded px-1.5 h-6 text-xs font-semibold bg-amber-50 text-amber-800 border border-amber-200 dark:bg-amber-500/15 dark:text-amber-200 dark:border-amber-500/40">
                  <AlertTriangle size={11} /> {f}
                </span>
              ))}
            </div>
          )}
        </div>
        {canEdit && (
          <Button variant="outline" onClick={() => setEditing(true)} className="gap-2">
            <Pencil size={14} /> Correct details
          </Button>
        )}
      </div>

      <dl className="grid grid-cols-2 md:grid-cols-4 gap-px rounded-xl border border-[var(--pt-border)] bg-[var(--pt-border)] overflow-hidden mb-5">
        {[
          ["Invoice date", day(inv.invoice_date)],
          ["Received", `${at(inv.received_at)}${inv.received_by_name ? ` · ${inv.received_by_name}` : ""}`],
          ["Branch", inv.branch_name ?? "—"],
        ].map(([k, v]) => (
          <div key={k} className="bg-[var(--pt-surface)] px-4 py-3">
            <dt className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">{k}</dt>
            <dd className="text-sm mt-0.5">{v}</dd>
          </div>
        ))}
        <div className="bg-[var(--pt-surface)] px-4 py-3">
          <dt className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">Purchase order</dt>
          <dd className="text-sm mt-0.5">
            {inv.purchase_order_id && inv.po_number
              ? <Link href={`/purchase-orders/${inv.purchase_order_id}`} className="font-mono font-semibold text-[var(--pt-green-700)] hover:underline">{inv.po_number}</Link>
              : "Received without an order"}
          </dd>
        </div>
      </dl>

      {inv.notes && <p className="text-sm text-[var(--pt-text-secondary)] mb-5 rounded-lg bg-[var(--pt-muted)] px-4 py-2.5">{inv.notes}</p>}

      {(inv.lines_total != null || inv.invoice_total != null) && (
        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 mb-5">
          <div className="rounded-xl border border-[var(--pt-border)] bg-[var(--pt-surface)] px-4 py-3">
            <p className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">Items add up to</p>
            <p className="text-xl font-bold tabular-nums mt-0.5">{inv.lines_total != null ? formatKES(inv.lines_total) : "—"}</p>
            {inv.uncosted_lines > 0 && <p className="text-xs text-[var(--pt-text-tertiary)] mt-0.5">{inv.uncosted_lines} item{inv.uncosted_lines === 1 ? "" : "s"} without a cost</p>}
          </div>
          <div className="rounded-xl border border-[var(--pt-border)] bg-[var(--pt-surface)] px-4 py-3">
            <p className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">Total on invoice</p>
            <p className="text-xl font-bold tabular-nums mt-0.5">{inv.invoice_total != null ? formatKES(inv.invoice_total) : "Not entered"}</p>
          </div>
          <div className={`rounded-xl border px-4 py-3 ${inv.difference != null
            ? "border-amber-200 bg-amber-50 dark:bg-amber-500/10 dark:border-amber-500/40"
            : "border-[var(--pt-border)] bg-[var(--pt-surface)]"}`}>
            <p className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">Check</p>
            {inv.difference != null ? (
              <p className="text-sm font-semibold mt-1 text-amber-800 dark:text-amber-200 flex items-start gap-1.5">
                <AlertTriangle size={14} className="mt-0.5 shrink-0" />
                Invoice is {formatKES(Math.abs(inv.difference))} {inv.difference > 0 ? "more" : "less"} than the items
              </p>
            ) : inv.invoice_total != null && inv.lines_total != null ? (
              <p className="text-sm font-semibold mt-1 text-[var(--pt-green-700)] flex items-center gap-1.5"><CheckCircle2 size={14} /> Totals match</p>
            ) : (
              <p className="text-sm mt-1 text-[var(--pt-text-secondary)]">Enter the invoice total to check it</p>
            )}
          </div>
        </div>
      )}

      <h2 className="text-sm font-bold mb-2">Items · {inv.items.length} line{inv.items.length === 1 ? "" : "s"}, {units.toLocaleString("en-KE")} units into stock</h2>
      <div className="rounded-xl border border-[var(--pt-border)] bg-[var(--pt-surface)] divide-y divide-[var(--pt-border)] mb-6">
        {inv.items.map((i) => {
          const pct = i.quantity > 0 && i.remaining != null ? Math.max(0, Math.min(100, (i.remaining / i.quantity) * 100)) : 0
          return (
            <div key={i.id} className="px-4 sm:px-5 py-3.5 grid grid-cols-1 md:grid-cols-[1.6fr_1fr_1.3fr] gap-x-4 gap-y-2">
              <div className="min-w-0">
                <p className="text-sm font-semibold">{i.product_name}{i.product_strength ? ` ${i.product_strength}` : ""}</p>
                <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5">
                  Batch <span className="font-mono">{i.batch_number}</span> · exp {day(i.expiry_date)}
                  {i.po_line ? " · on the order" : inv.purchase_order_id ? " · not on the order" : ""}
                </p>
              </div>
              <div className="text-sm">
                <p className="tabular-nums">
                  {i.packs} × {i.pack_label ?? (i.units_per_pack > 1 ? `pack of ${i.units_per_pack}` : "unit")}
                  {i.units_per_pack > 1 && <span className="text-[var(--pt-text-tertiary)]"> = {i.quantity.toLocaleString("en-KE")}</span>}
                </p>
                {i.pack_cost === 0 ? (
                  <p className="text-xs font-semibold text-[var(--pt-green-700)] mt-0.5">Free (bonus)</p>
                ) : i.pack_cost != null && (
                  <p className="text-xs text-[var(--pt-text-secondary)] tabular-nums mt-0.5">{formatKES(i.pack_cost)} each · {formatKES(i.line_total ?? 0)}</p>
                )}
              </div>
              <div className="text-xs">
                {i.remaining == null ? (
                  <p className="text-[var(--pt-text-tertiary)]">Batch no longer exists (product deleted)</p>
                ) : (
                  <>
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-[var(--pt-text-secondary)]">
                        Sold <span className="font-semibold text-[var(--pt-text)] tabular-nums">{i.sold.toLocaleString("en-KE")}</span>
                        {i.adjusted !== 0 && <> · adjusted <span className="font-semibold text-[var(--pt-text)] tabular-nums">{i.adjusted > 0 ? "+" : ""}{i.adjusted}</span></>}
                      </span>
                      <span className="font-semibold tabular-nums">{i.remaining.toLocaleString("en-KE")} left</span>
                    </div>
                    <div className="h-1.5 rounded-full bg-[var(--pt-muted-strong)] mt-1.5 overflow-hidden" aria-hidden>
                      <div className="h-full rounded-full bg-[var(--pt-green)]" style={{ width: `${pct}%` }} />
                    </div>
                    {i.product_id && (
                      <Link href={`/inventory/stock-card/${i.product_id}`} className="inline-flex items-center gap-1 mt-1.5 font-semibold text-[var(--pt-green-700)] hover:underline">
                        <History size={11} /> Stock card
                      </Link>
                    )}
                  </>
                )}
              </div>
            </div>
          )
        })}
      </div>

      <h2 className="text-sm font-bold mb-2">History</h2>
      <ol className="relative border-l border-[var(--pt-border)] ml-2 space-y-4 mb-8">
        {inv.trail.map((t, n) => {
          const d = describe(t)
          return (
            <li key={n} className="pl-5 relative">
              <span className="absolute -left-[5px] top-1.5 w-2.5 h-2.5 rounded-full bg-[var(--pt-green)] ring-4 ring-[var(--pt-bg)]" />
              <p className="text-sm font-semibold">{d.title}</p>
              <p className="text-xs text-[var(--pt-text-tertiary)]">{at(t.at)}{t.actor_name ? ` · ${t.actor_name}` : ""}</p>
              {d.lines.map((l) => <p key={l} className="text-xs text-[var(--pt-text-secondary)] mt-0.5">{l}</p>)}
            </li>
          )
        })}
      </ol>

      {editing && <EditDialog invoice={inv} open={editing} onOpenChange={setEditing} />}
    </div>
  )
}
