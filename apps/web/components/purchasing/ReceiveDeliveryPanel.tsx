"use client"

import { useState } from "react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { toast } from "sonner"
import { Loader2, Plus, ScanBarcode, Search, Trash2, PackageCheck, AlertTriangle, Gift, X } from "lucide-react"
import type { ProductWithStock } from "@pharmatrack/types"
import { useDebounce } from "@/lib/hooks/useDebounce"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { useBarcodeScanner } from "@/lib/barcode/useBarcodeScanner"
import { formatKES } from "@/lib/store/cartStore"
import { useCan } from "@/lib/store/sessionStore"
import type { PurchaseOrderDetail } from "@/lib/purchasing/load"
import { useIdempotencyKey } from "@/lib/api/useIdempotencyKey"
import { useConfirm } from "@/components/ui/confirm-dialog"
import {
  InvoiceFields, emptyInvoice, invoicePayload, invoiceProblem, duplicateMessage, type DuplicateInvoiceBody, type InvoiceDraft,
} from "@/components/purchasing/InvoiceFields"

interface BatchDraft {
  batch_number: string
  expiry_date: string
  quantity: string
  unit_cost: string
  /** Free packs (a supplier bonus): no cost, not counted against the order. */
  bonus?: boolean
}

/** An item on the invoice that wasn't on the order. */
interface Extra {
  product_id: string
  name: string
  strength: string | null
  pack_label: string | null
  units_per_pack: number
  base_unit: string | null
  gtin: string | null
  barcode_raw: string | null
  rows: BatchDraft[]
}

const today = () => new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Nairobi" }).format(new Date())
const toISODate = (d: Date) => new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Nairobi" }).format(d)
const blankRow = (unit_cost = ""): BatchDraft => ({ batch_number: "", expiry_date: "", quantity: "1", unit_cost })
const bonusRow = (): BatchDraft => ({ batch_number: "", expiry_date: "", quantity: "1", unit_cost: "", bonus: true })
const needsDetails = (r: BatchDraft) => !r.batch_number.trim() || !r.expiry_date

function extraFrom(p: ProductWithStock): Extra | null {
  const id = p.product_id || (p as { id?: string }).id
  if (!id) return null
  const upp = p.units_per_pack ?? 1
  return {
    product_id: id, name: p.name ?? "Item", strength: p.strength ?? null, pack_label: p.pack_label ?? null,
    units_per_pack: upp, base_unit: p.base_unit ?? null, gtin: p.gtin ?? null, barcode_raw: p.barcode_raw ?? null,
    rows: [blankRow(p.cost_price == null ? "" : String(Math.round(p.cost_price * upp * 100) / 100))],
  }
}

/**
 * Check a delivery in against its purchase order. Every line starts with the
 * outstanding quantity and the PO cost; staff fill in batch number + expiry
 * (or scan the GS1 DataMatrix to fill them), split a line into several
 * batches when the supplier mixes lots, and untick anything that didn't come.
 * Free (bonus) packs and items that weren't ordered go on the same invoice.
 * The delivery is saved as one supplier invoice (ADR-025): its number is
 * required, its printed total is checked against the lines.
 */
export function ReceiveDeliveryPanel({ order, onDone, onCancel }: {
  order: PurchaseOrderDetail
  onDone: () => void
  onCancel: () => void
}) {
  const qc = useQueryClient()
  const canSeeCost = useCan("cost.view")
  const open = order.items.filter((i) => i.product_id)
  const [included, setIncluded] = useState<Record<string, boolean>>(
    () => Object.fromEntries(open.map((i) => [i.id, i.quantity_received < i.quantity_ordered])),
  )
  const [batches, setBatches] = useState<Record<string, BatchDraft[]>>(() => Object.fromEntries(open.map((i) => [i.id, [{
    batch_number: "", expiry_date: "",
    quantity: String(Math.max(1, i.quantity_ordered - i.quantity_received)),
    unit_cost: i.unit_cost == null ? "" : String(i.unit_cost),
  }]])))
  const [extras, setExtras] = useState<Extra[]>([])
  const [closeOrder, setCloseOrder] = useState(false)
  const [invoice, setInvoice] = useState<InvoiceDraft>(() => emptyInvoice(order.invoice_number ?? ""))
  const [showInvoiceErrors, setShowInvoiceErrors] = useState(false)
  const confirm = useConfirm()
  const [saving, setSaving] = useState(false)
  const [lastScanned, setLastScanned] = useState<string | null>(null)

  const setBatch = (itemId: string, idx: number, patch: Partial<BatchDraft>) =>
    setBatches((b) => ({ ...b, [itemId]: b[itemId]!.map((x, i) => (i === idx ? { ...x, ...patch } : x)) }))
  const setExtraRow = (pid: string, idx: number, patch: Partial<BatchDraft>) =>
    setExtras((xs) => xs.map((x) => (x.product_id === pid ? { ...x, rows: x.rows.map((r, i) => (i === idx ? { ...r, ...patch } : r)) } : x)))

  function addExtra(x: Extra, fill?: Partial<BatchDraft>) {
    if (open.some((i) => i.product_id === x.product_id)) {
      setIncluded((s) => ({ ...s, [open.find((i) => i.product_id === x.product_id)!.id]: true }))
      toast.info(`${x.name} is on this order — it's ticked above`)
      return
    }
    setExtras((xs) => {
      const found = xs.find((e) => e.product_id === x.product_id)
      if (!found) return [...xs, { ...x, rows: [{ ...x.rows[0]!, ...fill }] }]
      // Scanned again: fill an empty row, or start a new lot.
      const idx = found.rows.findIndex((r) => !r.bonus && needsDetails(r))
      const rows = idx !== -1
        ? found.rows.map((r, i) => (i === idx ? { ...r, ...fill } : r))
        : fill?.batch_number && found.rows.some((r) => r.batch_number === fill.batch_number)
          ? found.rows
          : [...found.rows, { ...blankRow(found.rows[0]?.unit_cost ?? ""), ...fill }]
      return xs.map((e) => (e === found ? { ...e, rows } : e))
    })
    setLastScanned(`x-${x.product_id}`)
  }

  useBarcodeScanner({
    enabled: !saving,
    onScan: (e) => {
      if (!e.gtin) return
      const fill: Partial<BatchDraft> = {
        ...(e.batchNumber ? { batch_number: e.batchNumber } : {}),
        ...(e.expiryDate ? { expiry_date: toISODate(e.expiryDate) } : {}),
      }
      const line = open.find((i) => i.gtin === e.gtin || i.barcode_raw === e.gtin || i.gtin === e.raw || i.barcode_raw === e.raw)
      if (!line) {
        // Not ordered: already added as an extra, or look it up and add it.
        const extra = extras.find((x) => x.gtin === e.gtin || x.barcode_raw === e.gtin || x.gtin === e.raw || x.barcode_raw === e.raw)
        if (extra) { addExtra(extra, fill); toast.success(`Matched ${extra.name} (not on the order)`); return }
        void (async () => {
          try {
            const qs = new URLSearchParams({ barcode: e.gtin!, branch_id: order.branch_id, context: "receive" })
            const res = await fetch(`/api/products/lookup?${qs}`)
            const json = res.ok ? ((await res.json()) as { found: boolean; product?: ProductWithStock }) : { found: false }
            const x = json.found && json.product ? extraFrom(json.product) : null
            if (!x) { toast.error("That barcode isn't on this order or in your products"); return }
            addExtra(x, fill)
            toast.success(`${x.name} isn't on this order — added as an extra item`)
          } catch {
            toast.error("Couldn't look up that barcode")
          }
        })()
        return
      }
      setIncluded((s) => ({ ...s, [line.id]: true }))
      const rows = batches[line.id]!
      // Fill the first row still missing batch/expiry; if all are filled and
      // this is a different lot, start a new batch row.
      let idx = rows.findIndex((r) => !r.bonus && needsDetails(r))
      if (idx === -1 && e.batchNumber && !rows.some((r) => r.batch_number === e.batchNumber)) {
        setBatches((b) => ({ ...b, [line.id]: [...b[line.id]!, blankRow(rows[0]!.unit_cost)] }))
        idx = rows.length
      }
      if (idx !== -1) setTimeout(() => setBatch(line.id, idx, fill), 0)
      setLastScanned(line.id)
      toast.success(`Matched ${line.product_name}${e.batchNumber ? ` · batch ${e.batchNumber}` : ""}`)
    },
  })

  const t = today()
  const problems: string[] = []
  const check = (name: string, rows: BatchDraft[]) => rows.forEach((r, n) => {
    const where = `${name}${rows.length > 1 ? ` (${r.bonus ? "free packs" : `batch ${n + 1}`})` : ""}`
    if (!r.batch_number.trim()) problems.push(`${where}: batch number missing`)
    if (!r.expiry_date) problems.push(`${where}: expiry date missing`)
    else if (r.expiry_date <= t) problems.push(`${where}: already expired`)
    if (!(parseInt(r.quantity, 10) > 0)) problems.push(`${where}: quantity missing`)
  })
  const toBatch = (r: BatchDraft) => ({
    batch_number: r.batch_number.trim(),
    expiry_date: r.expiry_date,
    quantity: parseInt(r.quantity, 10) || 0,
    ...(r.bonus ? { bonus: true } : canSeeCost && r.unit_cost !== "" ? { unit_cost: Number(r.unit_cost) } : {}),
  })
  const payload = open.filter((i) => included[i.id]).map((i) => {
    check(i.product_name, batches[i.id]!)
    return { item_id: i.id, batches: batches[i.id]!.map(toBatch) }
  })
  const extrasPayload = extras.map((x) => {
    check(x.name, x.rows)
    return { product_id: x.product_id, batches: x.rows.map(toBatch) }
  })
  const receivingCount = payload.length
  const invoiceTotal = canSeeCost
    ? [...payload, ...extrasPayload].reduce((s, l) => s + l.batches.reduce((x, b) => x + ("unit_cost" in b ? (b.unit_cost ?? 0) : 0) * b.quantity, 0), 0)
    : null
  const paidPacks = (rows: BatchDraft[] | undefined) => (rows ?? []).filter((r) => !r.bonus).reduce((s, r) => s + (parseInt(r.quantity, 10) || 0), 0)
  const anyShort = open.some((i) => {
    if (!included[i.id]) return i.quantity_received < i.quantity_ordered
    return i.quantity_received + paidPacks(batches[i.id]) < i.quantity_ordered
  })

  // Rows still waiting for a batch number or expiry, in screen order.
  const missing = [
    ...open.filter((i) => included[i.id] && batches[i.id]!.some(needsDetails)).map((i) => i.id),
    ...extras.filter((x) => x.rows.some(needsDetails)).map((x) => `x-${x.product_id}`),
  ]
  function goToNextMissing() {
    const key = missing[0]
    if (!key) return
    const el = document.getElementById(`rcv-${key}`)
    el?.scrollIntoView({ block: "center", behavior: "smooth" })
    const input = el?.querySelectorAll<HTMLInputElement>("input[data-detail]")
    const empty = input ? [...input].find((x) => !x.value) : undefined
    setTimeout(() => empty?.focus(), 250)
    setLastScanned(key)
  }

  // Same delivery retried (e.g. after a timeout) → same key → booked in once.
  const idem = useIdempotencyKey()

  async function submit(confirmDuplicate = false) {
    const invoiceIssue = invoiceProblem(invoice)
    if (invoiceIssue) { setShowInvoiceErrors(true); toast.error(invoiceIssue); return }
    if (receivingCount + extrasPayload.length === 0) { toast.error("Tick at least one item that arrived"); return }
    if (problems.length > 0) { toast.error(problems[0]!); return }
    setSaving(true)
    try {
      const body = {
        lines: payload, ...(extrasPayload.length ? { extras: extrasPayload } : {}), close: closeOrder,
        invoice: { ...invoicePayload(invoice), confirm_duplicate: confirmDuplicate || undefined },
      }
      const res = await fetch(`/api/purchase-orders/${order.id}/receive`, {
        method: "POST",
        headers: { "Content-Type": "application/json", ...idem.headerFor({ order: order.id, body }) },
        body: JSON.stringify(body),
      })
      const json = (await res.json()) as { error?: string; batches?: number; complete?: boolean } & DuplicateInvoiceBody
      if (res.status === 409 && json.code === "duplicate_invoice") {
        setSaving(false)
        const again = await confirm(duplicateMessage(json), { title: "Same invoice number again?", confirmLabel: "It's a different invoice", cancelLabel: "Go back" })
        if (again) await submit(true)
        return
      }
      if (!res.ok) throw new Error(json.error ?? "Failed to receive delivery")
      idem.reset()
      toast.success(`Invoice ${invoice.invoice_number.trim()} saved · ${json.batches} batch${json.batches === 1 ? "" : "es"} added to stock${json.complete ? " — order complete" : " — order still has items outstanding"}`)
      void qc.invalidateQueries({ queryKey: ["purchase-order", order.id] })
      void qc.invalidateQueries({ queryKey: ["purchase-orders"] })
      void qc.invalidateQueries({ queryKey: ["supplier-invoices"] })
      void qc.invalidateQueries({ queryKey: ["inventory"] })
      void qc.invalidateQueries({ queryKey: ["products"] })
      onDone()
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "Failed to receive delivery")
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="space-y-4">
      <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] px-4 sm:px-5 py-4">
        <InvoiceFields value={invoice} onChange={setInvoice} linesTotal={invoiceTotal} showTotal={canSeeCost} showErrors={showInvoiceErrors} />
      </div>

      <div className="flex items-start gap-3 rounded-xl border border-[var(--pt-border)] bg-[var(--pt-green-50)] px-4 py-3">
        <ScanBarcode size={18} className="text-[var(--pt-green-600)] shrink-0 mt-0.5" />
        <p className="text-sm text-[var(--pt-text)]">
          Drugs and quantities come from the order. <span className="font-semibold">Scan each pack&apos;s barcode</span> to fill in
          its batch number and expiry, or type them. Untick anything that didn&apos;t arrive; anything extra the supplier sent goes at the bottom.
        </p>
      </div>

      <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] divide-y divide-[var(--pt-border)]">
        {open.map((i) => {
          const outstanding = Math.max(0, i.quantity_ordered - i.quantity_received)
          const rows = batches[i.id]!
          const on = !!included[i.id]
          return (
            <div key={i.id} id={`rcv-${i.id}`} className={`px-4 sm:px-5 py-4 transition-colors ${lastScanned === i.id ? "bg-[var(--pt-green-50)]/60" : ""} ${on ? "" : "opacity-55"}`}>
              <label className="flex items-start gap-3 cursor-pointer">
                <input type="checkbox" checked={on} onChange={(e) => setIncluded((s) => ({ ...s, [i.id]: e.target.checked }))} className="mt-1 accent-[var(--pt-green)]" />
                <div className="min-w-0 flex-1">
                  <p className="text-sm font-semibold">{i.product_name}{i.product_strength ? ` ${i.product_strength}` : ""}</p>
                  <p className="text-xs text-[var(--pt-text-secondary)]">
                    Ordered {i.quantity_ordered} × {i.pack_label ?? (i.units_per_pack > 1 ? `pack of ${i.units_per_pack}` : i.base_unit ?? "unit")}
                    {i.quantity_received > 0 ? ` · ${i.quantity_received} already received` : ""}
                    {outstanding === 0 ? " · complete" : ` · ${outstanding} outstanding`}
                  </p>
                </div>
              </label>
              {on && (
                <BatchRows rows={rows} canSeeCost={canSeeCost} orderedCost={i.unit_cost} today={t}
                  onChange={(idx, patch) => setBatch(i.id, idx, patch)}
                  onRemove={(idx) => setBatches((b) => ({ ...b, [i.id]: b[i.id]!.filter((_, n) => n !== idx) }))}
                  onAdd={(row) => setBatches((b) => ({ ...b, [i.id]: [...b[i.id]!, row ?? blankRow(rows[0]!.unit_cost)] }))} />
              )}
            </div>
          )
        })}
      </div>

      {/* Items the supplier sent that weren't on the order */}
      <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)]">
        <div className="px-4 sm:px-5 pt-4 pb-3">
          <p className="text-sm font-semibold">Items not on the order</p>
          <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5 mb-3">A substitute or something extra on the same invoice? Scan it, or search for it here.</p>
          <ExtraSearch branchId={order.branch_id} onPick={(p) => { const x = extraFrom(p); if (x) addExtra(x) }} />
        </div>
        {extras.length > 0 && (
          <div className="divide-y divide-[var(--pt-border)] border-t border-[var(--pt-border)]">
            {extras.map((x) => (
              <div key={x.product_id} id={`rcv-x-${x.product_id}`} className={`px-4 sm:px-5 py-4 transition-colors ${lastScanned === `x-${x.product_id}` ? "bg-[var(--pt-green-50)]/60" : ""}`}>
                <div className="flex items-start gap-3">
                  <div className="min-w-0 flex-1">
                    <p className="text-sm font-semibold flex items-center gap-2 flex-wrap">
                      {x.name}{x.strength ? ` ${x.strength}` : ""}
                      <span className="px-1.5 py-0.5 rounded text-[10px] font-bold bg-[var(--pt-muted-strong)] text-[var(--pt-text-secondary)]">Not ordered</span>
                    </p>
                    <p className="text-xs text-[var(--pt-text-secondary)]">
                      Packs of {x.pack_label ?? (x.units_per_pack > 1 ? `${x.units_per_pack}` : x.base_unit ?? "1 unit")}
                    </p>
                  </div>
                  <button onClick={() => setExtras((xs) => xs.filter((e) => e.product_id !== x.product_id))} aria-label={`Remove ${x.name}`}
                    className="w-8 h-8 rounded-md flex items-center justify-center text-[var(--pt-text-tertiary)] hover:bg-red-50 dark:hover:bg-red-500/15 hover:text-[var(--pt-red)]">
                    <X size={14} />
                  </button>
                </div>
                <BatchRows rows={x.rows} canSeeCost={canSeeCost} orderedCost={null} today={t} indent={false}
                  onChange={(idx, patch) => setExtraRow(x.product_id, idx, patch)}
                  onRemove={(idx) => setExtras((xs) => xs.map((e) => (e.product_id === x.product_id ? { ...e, rows: e.rows.filter((_, n) => n !== idx) } : e)))}
                  onAdd={(row) => setExtras((xs) => xs.map((e) => (e.product_id === x.product_id ? { ...e, rows: [...e.rows, row ?? blankRow(e.rows[0]?.unit_cost ?? "")] } : e)))} />
              </div>
            ))}
          </div>
        )}
      </div>

      <div className="sticky bottom-0 z-10 bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] px-4 sm:px-5 py-4 flex flex-col sm:flex-row sm:items-center justify-between gap-3 shadow-sm">
        <div className="space-y-1.5">
          <p className="text-sm">
            Receiving <span className="font-semibold">{receivingCount}</span> of {open.length} ordered items
            {extras.length > 0 && <> + <span className="font-semibold">{extras.length}</span> not ordered</>}
            {invoiceTotal != null && <> · items total <span className="font-semibold tabular-nums">{formatKES(invoiceTotal)}</span></>}
          </p>
          {missing.length > 0 && (
            <p className="text-xs text-amber-700 dark:text-amber-300 flex items-center gap-1.5">
              <AlertTriangle size={12} /> {missing.length} item{missing.length === 1 ? "" : "s"} still need{missing.length === 1 ? "s" : ""} a batch number or expiry
              <button type="button" onClick={goToNextMissing} className="font-semibold underline underline-offset-2">Go to next</button>
            </p>
          )}
          {anyShort && (
            <label className="flex items-center gap-2 text-sm text-[var(--pt-text-secondary)] cursor-pointer">
              <input type="checkbox" checked={closeOrder} onChange={(e) => setCloseOrder(e.target.checked)} className="accent-[var(--pt-green)]" />
              Some items are short — close the order anyway (no more deliveries expected)
            </label>
          )}
        </div>
        <div className="flex gap-2">
          <Button variant="outline" onClick={onCancel} disabled={saving}>Cancel</Button>
          <Button onClick={() => void submit()} disabled={saving} className="gap-2">
            {saving ? <Loader2 size={15} className="animate-spin" /> : <PackageCheck size={15} />} Confirm receipt
          </Button>
        </div>
      </div>
    </div>
  )
}

/** The batches of one item: batch no., expiry, packs and cost, plus free packs. */
function BatchRows({ rows, canSeeCost, orderedCost, today: t, onChange, onRemove, onAdd, indent = true }: {
  rows: BatchDraft[]
  canSeeCost: boolean
  /** Cost per pack on the order, to flag a different invoice price. */
  orderedCost: number | null
  today: string
  onChange: (idx: number, patch: Partial<BatchDraft>) => void
  onRemove: (idx: number) => void
  onAdd: (row?: BatchDraft) => void
  indent?: boolean
}) {
  const paidRows = rows.filter((r) => !r.bonus).length
  return (
    <div className={`mt-3 space-y-2 ${indent ? "ml-7" : ""}`}>
      {rows.map((r, idx) => {
        const expired = !!r.expiry_date && r.expiry_date <= t
        const costDiffers = canSeeCost && !r.bonus && orderedCost != null && r.unit_cost !== "" && Number(r.unit_cost) !== orderedCost
        // A line keeps at least one paid batch; free packs can always go.
        const removable = r.bonus || paidRows > 1
        return (
          <div key={idx} className={`grid grid-cols-2 sm:grid-cols-[1.3fr_1fr_0.6fr_0.9fr_auto] gap-2 items-end ${r.bonus ? "rounded-lg bg-[var(--pt-green-50)] p-2 -mx-2" : ""}`}>
            <label className="text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
              Batch no.
              <Input data-detail value={r.batch_number} onChange={(e) => onChange(idx, { batch_number: e.target.value })} className="h-9 mt-1 normal-case font-mono tracking-normal" placeholder="e.g. AMX2310" />
            </label>
            <label className="text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
              Expiry
              <Input data-detail type="date" value={r.expiry_date} onChange={(e) => onChange(idx, { expiry_date: e.target.value })}
                className={`h-9 mt-1 normal-case tracking-normal ${expired ? "border-[var(--pt-red)]" : ""}`} />
            </label>
            <label className="text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
              {r.bonus ? "Free packs" : "Packs"}
              <Input inputMode="numeric" value={r.quantity} onChange={(e) => onChange(idx, { quantity: e.target.value.replace(/\D/g, "") })} className="h-9 mt-1 tabular-nums" />
            </label>
            {r.bonus ? (
              <span className="h-9 flex items-center gap-1.5 text-xs font-semibold text-[var(--pt-green-700)]"><Gift size={13} /> Free (bonus)</span>
            ) : canSeeCost ? (
              <label className="text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
                Cost / pack
                <Input type="number" min={0} step="0.01" value={r.unit_cost} onChange={(e) => onChange(idx, { unit_cost: e.target.value })}
                  className={`h-9 mt-1 tabular-nums ${costDiffers ? "border-amber-400" : ""}`} />
              </label>
            ) : <span />}
            <div className="flex items-center gap-1 pb-0.5">
              {removable && (
                <button onClick={() => onRemove(idx)} aria-label={r.bonus ? "Remove free packs" : "Remove batch"}
                  className="w-8 h-8 rounded-md flex items-center justify-center text-[var(--pt-text-tertiary)] hover:bg-red-50 dark:hover:bg-red-500/15 hover:text-[var(--pt-red)]">
                  <Trash2 size={13} />
                </button>
              )}
            </div>
            {costDiffers && (
              <p className="col-span-full text-[11px] text-amber-700 dark:text-amber-300 flex items-center gap-1">
                <AlertTriangle size={11} /> Ordered at {formatKES(orderedCost!)}/pack — invoice is {Number(r.unit_cost) > orderedCost! ? "higher" : "lower"} by {formatKES(Math.abs(Number(r.unit_cost) - orderedCost!))}
              </p>
            )}
          </div>
        )
      })}
      <div className="flex flex-wrap gap-x-4 gap-y-1">
        <button onClick={() => onAdd()} className="text-xs font-semibold text-[var(--pt-green-600)] flex items-center gap-1 hover:underline">
          <Plus size={12} /> Another batch of this item
        </button>
        <button onClick={() => onAdd(bonusRow())} className="text-xs font-semibold text-[var(--pt-green-600)] flex items-center gap-1 hover:underline">
          <Gift size={12} /> Free (bonus) packs
        </button>
      </div>
    </div>
  )
}

/** Find a product to add as an item that wasn't ordered. */
function ExtraSearch({ branchId, onPick }: { branchId: string; onPick: (p: ProductWithStock) => void }) {
  const [q, setQ] = useState("")
  const debounced = useDebounce(q, 250)
  const { data, isFetching } = useQuery<{ products: ProductWithStock[] }>({
    queryKey: ["receive-extra-search", branchId, debounced],
    enabled: debounced.trim().length >= 2,
    queryFn: async () => {
      const qs = new URLSearchParams({ q: debounced.trim(), branch_id: branchId, context: "receive" })
      const res = await fetch(`/api/products/search?${qs}`)
      return res.ok ? (res.json() as Promise<{ products: ProductWithStock[] }>) : { products: [] }
    },
  })
  const results = debounced.trim().length >= 2 ? (data?.products ?? []).slice(0, 8) : []
  const pick = (p: ProductWithStock) => { onPick(p); setQ("") }
  return (
    <div className="relative">
      <Search size={15} className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--pt-text-tertiary)]" />
      <Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search a drug that came but wasn't ordered…" className="pl-9 h-10"
        onKeyDown={(e) => {
          if (e.key === "Enter" && results[0]) { e.preventDefault(); pick(results[0]) }
          if (e.key === "Escape") setQ("")
        }} />
      {isFetching && <Loader2 size={14} className="absolute right-3 top-1/2 -translate-y-1/2 animate-spin text-[var(--pt-text-tertiary)]" />}
      {results.length > 0 && (
        <div className="absolute z-20 mt-1 w-full bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] shadow-lg overflow-hidden">
          {results.map((p) => (
            <button key={p.product_id ?? p.name} onClick={() => pick(p)}
              className="w-full text-left px-4 py-2.5 hover:bg-[var(--pt-muted)] flex items-center justify-between gap-3 text-sm">
              <span className="truncate">{p.name}{p.strength ? ` ${p.strength}` : ""}</span>
              <span className="text-xs text-[var(--pt-text-secondary)] shrink-0">{p.stock_on_hand ?? 0} on hand</span>
            </button>
          ))}
        </div>
      )}
    </div>
  )
}
