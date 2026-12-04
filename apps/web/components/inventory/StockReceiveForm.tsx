"use client"

import { useState, useRef, useEffect, useCallback } from "react"
import { OpenOrdersHint } from "@/components/purchasing/OpenOrdersHint"
import { ScanLine, Trash2, CheckCircle2, Info, Plus, Search, Tag } from "lucide-react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { parseBarcode, type BarcodeScanEvent } from "@pharmatrack/core"
import { Button } from "@/components/ui/button"
import { toast } from "sonner"
import { useBarcodeScanner } from "@/lib/barcode/useBarcodeScanner"
import { NewProductDialog } from "@/components/inventory/NewProductDialog"
import { useProductLookup } from "@/lib/hooks/useProductLookup"
import { useDebounce } from "@/lib/hooks/useDebounce"
import { formatKES } from "@/lib/store/cartStore"
import { LabelPrintDialog } from "@/components/labels/LabelPrintDialog"
import type { LabelItem, LabelSize } from "@/components/labels/LabelPDF"
import type { ProductWithStock, Organization } from "@pharmatrack/types"
import { useIdempotencyKey } from "@/lib/api/useIdempotencyKey"
import Link from "next/link"
import { useConfirm } from "@/components/ui/confirm-dialog"
import {
  InvoiceFields, emptyInvoice, invoicePayload, invoiceProblem, duplicateMessage, type DuplicateInvoiceBody, type InvoiceDraft,
} from "@/components/purchasing/InvoiceFields"

interface ReceiveItem {
  /** Stable per line — keys its Idempotency-Key so a retry can't post it twice. */
  lineId: string
  productId: string
  productName: string
  gtin: string | null
  barcodeRaw: string | null
  batchNumber: string
  expiryDate: string
  qty: number
  unitsPerPack: number
  packLabel: string | null
  costPrice: number | null
}

// Cap per-item copies for the post-receipt "print labels" prompt — a huge
// delivery shouldn't silently generate a thousand-page PDF; the pharmacist
// can always re-run it in batches from the product/pack-size screens instead.
// Products store cost per base unit; the receive form works per pack (what's
// on the supplier invoice), so prefill with base-unit cost × units per pack.
function packCost(p: { cost_price?: number | null; units_per_pack?: number | null }): string {
  if (p.cost_price == null) return ""
  return String(Math.round(p.cost_price * (p.units_per_pack ?? 1) * 100) / 100)
}

const MAX_LABEL_COPIES_PER_ITEM = 100

interface Props {
  branchId: string
  suppliers: Array<{ id: string; name: string }>
  /** "Go to inventory" after a delivery is posted. */
  onDone: () => void
}

/** A scan waiting for its lookup; `n` makes a repeat scan of the same code count. */
interface PendingScan { code: string; n: number; batch: string | null; expiry: string | null }

// Calendar dates in Nairobi time — toISOString() is UTC and turned a scanned
// 30 Nov expiry into 29 Nov (the parser builds local-midnight dates).
const nairobiDate = (d: Date) => new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Nairobi" }).format(d)
const today = () => nairobiDate(new Date())
/** Expiry within ~6 months: allowed, but worth a second look before shelving. */
const SHORT_DATED_DAYS = 182

function ReceiveItemCard({ item, index, onRemove }: { item: ReceiveItem; index: number; onRemove: () => void }) {
  const totalUnits = item.qty * item.unitsPerPack
  const totalCost = item.costPrice != null ? item.costPrice * item.qty : null
  return (
    <div className="flex gap-3 py-4 border-b border-[var(--pt-border)] last:border-b-0">
      <span className="w-6 h-6 rounded-full bg-[var(--pt-muted-strong)] flex items-center justify-center text-[10px] font-bold text-[var(--pt-text-secondary)] shrink-0 mt-0.5">
        {index + 1}
      </span>
      <div className="flex-1 min-w-0">
        <p className="text-sm font-semibold">{item.productName}</p>
        <div className="flex flex-wrap gap-x-4 gap-y-0.5 mt-1 text-xs text-[var(--pt-text-secondary)]">
          <span>
            <strong className="text-[var(--pt-text)]">{item.qty}</strong>{" "}
            {item.packLabel ?? "units"} × {item.unitsPerPack} = {totalUnits.toLocaleString()} units
          </span>
          <span>
            Batch <span className="font-mono font-semibold">{item.batchNumber}</span>
          </span>
          <span>
            Exp{" "}
            {new Date(item.expiryDate).toLocaleDateString("en-KE", {
              month: "short", year: "numeric",
            })}
          </span>
        </div>
      </div>
      <div className="text-right shrink-0">
        {totalCost != null && (
          <p className="text-sm font-semibold tabular-nums">{formatKES(totalCost)}</p>
        )}
        <button
          onClick={onRemove}
          aria-label={`Remove ${item.productName}`}
          title="Remove from the list"
          className="mt-1 w-10 h-10 rounded-lg flex items-center justify-center text-[var(--pt-text-tertiary)] hover:text-[var(--pt-red)] hover:bg-[var(--pt-red-50)] transition-colors ml-auto"
        >
          <Trash2 size={15} />
        </button>
      </div>
    </div>
  )
}

export function StockReceiveForm({ branchId, suppliers, onDone }: Props) {
  const queryClient = useQueryClient()
  // What's in the barcode box; a code is only looked up on Enter or a scan,
  // not on every keystroke (which used to look up every half-typed prefix).
  const [barcodeText, setBarcodeText] = useState("")
  const [scan, setScan] = useState<PendingScan | null>(null)
  const scanSeq = useRef(0)
  const [unknownCode, setUnknownCode] = useState<PendingScan | null>(null)
  const [newProductOpen, setNewProductOpen] = useState(false)
  const [receiveList, setReceiveList] = useState<ReceiveItem[]>([])
  const idem = useIdempotencyKey()
  const [lastReceived, setLastReceived] = useState<ReceiveItem[]>([])
  const [selectedSupplierId, setSelectedSupplierId] = useState<string>("")
  const [posting, setPosting] = useState(false)
  // One delivery = one supplier invoice (ADR-025); its number is required.
  const [invoice, setInvoice] = useState<InvoiceDraft>(() => emptyInvoice())
  const [showInvoiceErrors, setShowInvoiceErrors] = useState(false)
  const [savedInvoice, setSavedInvoice] = useState<{ id: string; invoice_number: string | null } | null>(null)
  const confirm = useConfirm()

  // Form state for the "just scanned" card
  const [pendingProduct, setPendingProduct] = useState<ProductWithStock | null>(null)
  const [pendingBatch, setPendingBatch] = useState("")
  const [pendingExpiry, setPendingExpiry] = useState("")
  // Text, so the box can be cleared while typing (it used to snap back to 1).
  const [pendingQtyText, setPendingQtyText] = useState("1")
  const [pendingCost, setPendingCost] = useState<string>("")
  const [showErrors, setShowErrors] = useState(false)
  const pendingQty = parseInt(pendingQtyText, 10) || 0

  const { data: lookupData, isFetching } = useProductLookup(scan?.code ?? null, branchId, "receive")

  const { data: settingsData } = useQuery<{ org: Organization }>({
    queryKey: ["settings"],
    queryFn: async () => {
      const res = await fetch("/api/settings")
      if (!res.ok) throw new Error("Failed to load settings")
      return res.json() as Promise<{ org: Organization }>
    },
    staleTime: 60_000,
  })
  const labelSize: LabelSize = settingsData?.org.label_size ?? "40x30mm"
  const [labelItems, setLabelItems] = useState<LabelItem[] | null>(null)

  // Search products by name/brand (alternative to scanning).
  const [searchText, setSearchText] = useState("")
  const q = useDebounce(searchText, 250)
  const { data: searchResults } = useQuery<ProductWithStock[]>({
    queryKey: ["receiveSearch", q, branchId],
    queryFn: async () => {
      const res = await fetch(`/api/products/search?q=${encodeURIComponent(q)}&branch_id=${branchId}&context=receive`)
      if (!res.ok) return []
      const json = (await res.json()) as { products: ProductWithStock[] }
      return json.products
    },
    enabled: q.trim().length >= 2,
    staleTime: 30_000,
  })

  // Put a product in the "receive" card. Batch and expiry come from the
  // barcode when it carried them (square GS1 codes) — never made up: a fake
  // batch number breaks recalls and first-expiry-first-out.
  const selectProduct = useCallback((p: ProductWithStock, from?: { batch: string | null; expiry: string | null }) => {
    setPendingProduct(p)
    setPendingBatch(from?.batch ?? "")
    setPendingExpiry(from?.expiry ?? "")
    setPendingQtyText("1")
    setPendingCost(packCost(p))
    setShowErrors(false)
    setSearchText("")
    setUnknownCode(null)
  }, [])

  // A scan (or Enter in the barcode box): look the code up once.
  const commitScan = useCallback((event: BarcodeScanEvent) => {
    // A GTIN when there is one; otherwise the code itself (our "PT…" labels, UPC…).
    const code = (event.gtin ?? event.raw).trim()
    if (code.length < 3) return
    setBarcodeText("")
    setUnknownCode(null)
    setScan({
      code,
      n: ++scanSeq.current,
      batch: event.batchNumber ?? null,
      expiry: event.expiryDate ? nairobiDate(event.expiryDate) : null,
    })
  }, [])

  // When a scan's lookup comes back, fill the card — or say we don't know it.
  const handledScan = useRef(0)
  useEffect(() => {
    if (!scan || !lookupData || handledScan.current === scan.n) return
    handledScan.current = scan.n
    /* eslint-disable react-hooks/set-state-in-effect */
    if (lookupData.found && lookupData.product) selectProduct(lookupData.product, scan)
    else setUnknownCode(scan)
    setScan(null)
    /* eslint-enable react-hooks/set-state-in-effect */
  }, [lookupData, scan, selectProduct])

  useBarcodeScanner({
    enabled: !posting && !newProductOpen,
    onScan: commitScan,
  })

  // What's wrong with the card, field by field (shown after a first try).
  const expiryPast = !!pendingExpiry && pendingExpiry < today()
  const fieldErrors = {
    batch: pendingBatch.trim() ? null : "Enter the batch number from the pack",
    expiry: !pendingExpiry ? "Enter the expiry date" : expiryPast ? "This batch has already expired — don't receive it" : null,
    qty: pendingQty >= 1 ? null : "Enter how many were delivered",
  }
  const daysToExpiry = pendingExpiry ? Math.round((Date.parse(pendingExpiry) - Date.parse(today())) / 86_400_000) : null
  const shortDated = daysToExpiry !== null && !expiryPast && daysToExpiry < SHORT_DATED_DAYS

  function addToList() {
    if (!pendingProduct) return
    if (fieldErrors.batch || fieldErrors.expiry || fieldErrors.qty) {
      setShowErrors(true)
      return
    }
    setLastReceived([])
    setReceiveList((prev) => [
      ...prev,
      {
        lineId: crypto.randomUUID(),
        productId: pendingProduct.product_id!,
        productName: pendingProduct.name!,
        gtin: pendingProduct.gtin,
        barcodeRaw: pendingProduct.barcode_raw,
        batchNumber: pendingBatch,
        expiryDate: pendingExpiry,
        qty: pendingQty,
        unitsPerPack: pendingProduct.units_per_pack ?? 1,
        packLabel: pendingProduct.pack_label,
        costPrice: pendingCost ? parseFloat(pendingCost) : null,
      },
    ])
    setPendingProduct(null)
    setPendingBatch("")
    setPendingExpiry("")
    setPendingQtyText("1")
    setPendingCost("")
    setShowErrors(false)
    toast.success(`${pendingProduct.name} added to receive list`)
  }

  function removeLine(lineId: string) {
    const index = receiveList.findIndex((i) => i.lineId === lineId)
    const line = receiveList[index]
    if (!line) return
    setReceiveList((prev) => prev.filter((i) => i.lineId !== lineId))
    toast(`${line.productName} removed`, {
      action: { label: "Undo", onClick: () => setReceiveList((prev) => [...prev.slice(0, index), line, ...prev.slice(index)]) },
    })
  }

  async function postReceiving(confirmDuplicate = false) {
    if (receiveList.length === 0) return
    const invoiceIssue = invoiceProblem(invoice)
    if (invoiceIssue) {
      setShowInvoiceErrors(true)
      toast.error(invoiceIssue)
      document.getElementById("inv-number")?.focus()
      return
    }
    setPosting(true)
    // The whole delivery is one request and one transaction: it all goes in,
    // or nothing does. The Idempotency-Key makes a retry after a timeout
    // replay the first answer instead of booking the stock twice.
    const body = {
      branch_id: branchId,
      supplier_id: selectedSupplierId || null,
      invoice: { ...invoicePayload(invoice), confirm_duplicate: confirmDuplicate || undefined },
      lines: receiveList.map((item) => ({
        product_id: item.productId,
        batch_number: item.batchNumber,
        expiry_date: item.expiryDate,
        packs: item.qty,
        // Cost per PACK as on the invoice; the server stores per base unit.
        pack_cost: item.costPrice == null || Number.isNaN(item.costPrice) ? null : item.costPrice,
      })),
    }
    try {
      const res = await fetch("/api/supplier-invoices", {
        method: "POST",
        headers: { "Content-Type": "application/json", ...idem.headerFor({ body }) },
        body: JSON.stringify(body),
      })
      const json = (await res.json().catch(() => ({}))) as {
        error?: string; batches?: number; invoice?: { id: string; invoice_number: string | null }
      } & DuplicateInvoiceBody
      if (res.status === 409 && json.code === "duplicate_invoice") {
        setPosting(false)
        const again = await confirm(duplicateMessage(json), { title: "Same invoice number again?", confirmLabel: "It's a different invoice", cancelLabel: "Go back" })
        if (again) await postReceiving(true)
        return
      }
      if (!res.ok) {
        toast.error(json.error ?? `Couldn't save the delivery (error ${res.status}). Nothing was added; try again.`, { duration: 12_000 })
        return
      }
      setLastReceived(receiveList)
      setSavedInvoice(json.invoice ?? null)
      setReceiveList([])
      setInvoice(emptyInvoice())
      setShowInvoiceErrors(false)
      idem.reset()
      void queryClient.invalidateQueries({
        predicate: (q) => ["inventory", "productSearch", "receiveSearch", "productLookup", "supplier-invoices"].includes(String(q.queryKey[0])),
      })
      toast.success(`Invoice ${json.invoice?.invoice_number ?? ""} saved · ${json.batches ?? receiveList.length} batch(es) added to stock`)
    } catch {
      toast.error("No connection — nothing was saved. The list is still here; post it again when you're back online.", { duration: 12_000 })
    } finally {
      setPosting(false)
    }
  }

  function printLabelsForBatch() {
    const items: LabelItem[] = lastReceived
      .filter((item) => item.gtin || item.barcodeRaw)
      .map((item) => ({
        code: (item.gtin ?? item.barcodeRaw)!,
        productName: item.productName,
        price: null,
        copies: Math.min(item.qty, MAX_LABEL_COPIES_PER_ITEM),
      }))
    if (items.length === 0) {
      toast.error("None of the received items have a barcode yet")
      return
    }
    setLabelItems(items)
  }

  const totalCost = receiveList.reduce(
    (s, i) => s + (i.costPrice != null ? i.costPrice * i.qty : 0),
    0,
  )

  return (
    <div className="grid grid-cols-1 xl:grid-cols-[1.1fr_1fr] gap-5">
      {/* LEFT — scan + details */}
      <div className="space-y-4">
        {/* Supplier + scan input */}
        <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] p-6 space-y-4">
          {/* Supplier */}
          <div>
            <label className="block text-xs font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide mb-1.5">
              Supplier
            </label>
            <select
              value={selectedSupplierId}
              onChange={(e) => setSelectedSupplierId(e.target.value)}
              className="w-full h-10 px-3 border border-[var(--pt-border)] rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)] focus:border-transparent bg-[var(--pt-surface)]"
            >
              <option value="">— Select supplier (recommended)</option>
              {suppliers.map((s) => (
                <option key={s.id} value={s.id}>{s.name}</option>
              ))}
            </select>
          </div>

          {receiveList.length === 0 && <OpenOrdersHint branchId={branchId} supplierId={selectedSupplierId} />}

          <InvoiceFields
            value={invoice}
            onChange={setInvoice}
            linesTotal={totalCost > 0 ? totalCost : null}
            showTotal
            showErrors={showInvoiceErrors}
          />

          {/* Scan input */}
          <div>
            <label className="block text-xs font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide mb-1.5">
              Scan delivery barcode
            </label>
            <div className="relative">
              <ScanLine
                size={20}
                className="absolute left-4 top-1/2 -translate-y-1/2 text-[var(--pt-green)]"
              />
              <input
                type="text"
                placeholder="Scan, or type a barcode and press Enter" data-tour="receive-find"
                aria-label="Barcode"
                value={barcodeText}
                onChange={(e) => setBarcodeText(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key !== "Enter") return
                  e.preventDefault()
                  commitScan(parseBarcode(barcodeText.trim()))
                }}
                className="w-full h-14 pl-12 pr-28 text-[15px] border border-[var(--pt-border)] rounded-xl focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)] focus:border-transparent"
              />
              <div className="absolute right-4 top-1/2 -translate-y-1/2 flex items-center gap-1.5 px-2 py-1 bg-[var(--pt-green-50)] rounded-full text-[11px] font-semibold text-[var(--pt-green-600)]">
                <span className="w-1.5 h-1.5 rounded-full bg-[var(--pt-green)] animate-pulse" />
                {isFetching ? "Looking up…" : "Ready"}
              </div>
            </div>
            <p className="text-xs text-[var(--pt-text-secondary)] mt-1.5">
              {receiveList.length} item{receiveList.length !== 1 ? "s" : ""} added to this session
            </p>
          </div>

          {/* Search product (no barcode needed) */}
          <div>
            <label className="block text-xs font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide mb-1.5">
              Or search by name
            </label>
            <div className="relative">
              <Search size={18} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-[var(--pt-text-tertiary)] pointer-events-none" />
              <input
                type="text"
                placeholder="Search product name or brand…"
                value={searchText}
                onChange={(e) => setSearchText(e.target.value)}
                className="w-full h-11 pl-10 pr-3 text-sm border border-[var(--pt-border)] rounded-xl focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)] focus:border-transparent"
              />
            </div>
            {q.trim().length >= 2 && searchResults && (
              searchResults.length > 0 ? (
                <div className="mt-2 max-h-60 overflow-y-auto rounded-lg border border-[var(--pt-border)] divide-y divide-[var(--pt-border)]">
                  {searchResults.map((p) => (
                    <button
                      key={p.product_id}
                      onClick={() => selectProduct(p)}
                      className="w-full flex items-center justify-between gap-3 px-3 py-2.5 text-left hover:bg-[var(--pt-muted)] transition-colors"
                    >
                      <div className="min-w-0">
                        <p className="text-sm font-medium truncate">
                          {p.name}{p.strength ? ` ${p.strength}` : ""}
                        </p>
                        <p className="text-xs text-[var(--pt-text-tertiary)] truncate">
                          {[p.brand_name, p.dosage_form].filter(Boolean).join(" · ") || p.base_unit} · {p.stock_on_hand ?? 0} in stock
                        </p>
                      </div>
                      <Plus size={16} className="text-[var(--pt-green-600)] shrink-0" />
                    </button>
                  ))}
                </div>
              ) : (
                <p className="text-xs text-[var(--pt-text-tertiary)] mt-2">No products match “{q}”.</p>
              )
            )}
          </div>
        </div>

        {/* A barcode we don't know — new products turn up in most deliveries */}
        {unknownCode && !pendingProduct && (
          <div role="alert" className="flex flex-wrap items-center justify-between gap-3 bg-amber-50 dark:bg-amber-500/10 border border-amber-200 dark:border-amber-500/30 rounded-xl p-4">
            <div className="min-w-0">
              <p className="text-sm font-semibold">This barcode isn&apos;t in your products yet</p>
              <p className="text-xs font-mono text-[var(--pt-text-secondary)] mt-0.5 break-all">{unknownCode.code}</p>
            </div>
            <div className="flex gap-2 shrink-0">
              <Button variant="outline" size="sm" onClick={() => setUnknownCode(null)}>Dismiss</Button>
              <Button size="sm" onClick={() => setNewProductOpen(true)} className="gap-1.5 bg-[var(--pt-green)] hover:bg-[var(--pt-green-600)] text-white">
                <Plus size={14} /> Add it now
              </Button>
            </div>
          </div>
        )}

        {/* Scanned product card */}
        {pendingProduct && (
          <div className="bg-[var(--pt-surface)] rounded-xl border-2 border-[var(--pt-green)] overflow-hidden">
            <div className="flex items-center gap-2 px-4 py-2.5 bg-[var(--pt-green-50)] text-[var(--pt-green-600)] text-xs font-semibold">
              <CheckCircle2 size={13} />
              Product selected
            </div>
            <div className="p-5 space-y-4">
              <div className="flex items-start gap-4">
                <div className="w-14 h-14 rounded-xl bg-[var(--pt-muted-strong)] flex items-center justify-center text-[var(--pt-text-tertiary)] shrink-0 text-2xl">
                  💊
                </div>
                <div>
                  <p className="text-lg font-bold">{pendingProduct.name}</p>
                  <p className="text-xs font-mono text-[var(--pt-text-secondary)] mt-1">
                    {pendingProduct.gtin ?? "—"} · {pendingProduct.brand_name ?? ""}
                  </p>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label htmlFor="receive-batch" className="block text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide mb-1">
                    Batch number
                  </label>
                  <input
                    id="receive-batch"
                    type="text"
                    value={pendingBatch}
                    onChange={(e) => setPendingBatch(e.target.value)}
                    aria-invalid={showErrors && !!fieldErrors.batch}
                    className={`w-full h-10 px-3 border rounded-lg text-sm font-mono focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)] focus:border-transparent ${showErrors && fieldErrors.batch ? "border-[var(--pt-red)]" : "border-[var(--pt-border)]"}`}
                    placeholder="As printed on the pack" data-tour="receive-batch"
                  />
                  {showErrors && fieldErrors.batch && <p className="text-[11px] text-[var(--pt-red)] mt-1">{fieldErrors.batch}</p>}
                </div>
                <div>
                  <label htmlFor="receive-expiry" className="block text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide mb-1">
                    Expiry date
                  </label>
                  <input
                    id="receive-expiry"
                    type="date"
                    min={today()}
                    value={pendingExpiry}
                    onChange={(e) => setPendingExpiry(e.target.value)}
                    aria-invalid={(showErrors && !!fieldErrors.expiry) || expiryPast}
                    className={`w-full h-10 px-3 border rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)] focus:border-transparent ${(showErrors && fieldErrors.expiry) || expiryPast ? "border-[var(--pt-red)]" : "border-[var(--pt-border)]"}`}
                  />
                  {((showErrors && fieldErrors.expiry) || expiryPast) && <p className="text-[11px] text-[var(--pt-red)] mt-1">{fieldErrors.expiry}</p>}
                  {shortDated && (
                    <p className="text-[11px] text-amber-700 dark:text-amber-300 mt-1">
                      Short-dated — expires in {daysToExpiry! < 60 ? `${daysToExpiry} days` : `about ${Math.round(daysToExpiry! / 30)} months`}.
                    </p>
                  )}
                </div>
                <div>
                  <label htmlFor="receive-qty" className="block text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide mb-1">
                    Qty ({pendingProduct.pack_label ?? "packs"})
                  </label>
                  <input
                    id="receive-qty"
                    type="text"
                    inputMode="numeric"
                    value={pendingQtyText}
                    onChange={(e) => setPendingQtyText(e.target.value.replace(/\D/g, "").slice(0, 6))}
                    onFocus={(e) => e.currentTarget.select()}
                    aria-invalid={showErrors && !!fieldErrors.qty}
                    className={`w-full h-10 px-3 border rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)] focus:border-transparent ${showErrors && fieldErrors.qty ? "border-[var(--pt-red)]" : "border-[var(--pt-border)]"}`}
                  />
                  {showErrors && fieldErrors.qty
                    ? <p className="text-[11px] text-[var(--pt-red)] mt-1">{fieldErrors.qty}</p>
                    : (
                      <p className="text-[11px] text-[var(--pt-text-tertiary)] mt-1">
                        = {(pendingQty * (pendingProduct.units_per_pack ?? 1)).toLocaleString()} {pendingProduct.base_unit}s
                      </p>
                    )}
                </div>
                <div>
                  <label htmlFor="receive-cost" className="block text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide mb-1">
                    Cost per {pendingProduct.pack_label ?? "unit"} (KSh)
                  </label>
                  <input
                    id="receive-cost"
                    type="number"
                    min={0}
                    step={0.01}
                    inputMode="decimal"
                    value={pendingCost}
                    onChange={(e) => setPendingCost(e.target.value)}
                    placeholder="0.00"
                    className="w-full h-10 px-3 border border-[var(--pt-border)] rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)] focus:border-transparent"
                  />
                </div>
              </div>

              <Button data-tour="receive-save"
                onClick={addToList}
                disabled={expiryPast}
                className="w-full gap-2 bg-[var(--pt-green)] hover:bg-[var(--pt-green-600)] text-white h-10"
              >
                <Plus size={16} />
                Add to receiving list
              </Button>
            </div>
          </div>
        )}

        {/* What just went into stock — next steps */}
        {lastReceived.length > 0 && !pendingProduct && (
          <div role="status" className="bg-[var(--pt-green-50)] border border-[var(--pt-green)] rounded-xl p-4 space-y-3">
            <p className="text-sm font-semibold text-[var(--pt-green-600)] flex items-center gap-2">
              <CheckCircle2 size={16} />
              {lastReceived.length} batch{lastReceived.length !== 1 ? "es" : ""} added to stock
              {receiveList.length > 0 && ` · ${receiveList.length} still to post`}
            </p>
            {savedInvoice && (
              <p className="text-xs text-[var(--pt-text-secondary)]">
                Saved as invoice{" "}
                <Link href={`/purchase-orders/invoices/${savedInvoice.id}`} className="font-semibold font-mono text-[var(--pt-green-700)] hover:underline">
                  {savedInvoice.invoice_number ?? "—"}
                </Link>
                : open it any time to trace where this stock went.
              </p>
            )}
            <div className="flex flex-wrap gap-2">
              <Button size="sm" onClick={printLabelsForBatch} className="gap-1.5 bg-[var(--pt-green)] hover:bg-[var(--pt-green-600)] text-white">
                <Tag size={13} /> Print labels
              </Button>
              <Button size="sm" variant="outline" onClick={() => { setLastReceived([]); document.querySelector<HTMLInputElement>('[data-tour="receive-find"]')?.focus() }}>
                Receive another delivery
              </Button>
              <Button size="sm" variant="outline" onClick={onDone}>Go to inventory</Button>
            </div>
          </div>
        )}

        {/* Tip */}
        <div className="flex gap-2.5 bg-blue-50 dark:bg-blue-500/15 border border-blue-100 dark:border-blue-500/30 rounded-xl p-4">
          <Info size={14} className="text-blue-600 dark:text-blue-400 mt-0.5 shrink-0" />
          <p className="text-xs text-blue-800 dark:text-blue-200 leading-relaxed">
            <strong>Tip</strong> — a small square barcode fills in the batch number and expiry for
            you. A striped barcode only finds the product, so type those two from the pack.
          </p>
        </div>
      </div>

      {/* RIGHT — receive list */}
      <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] flex flex-col overflow-hidden">
        <div className="flex items-center justify-between px-5 py-4 border-b border-[var(--pt-border)] shrink-0">
          <div>
            <p className="text-[15px] font-bold">Receiving list</p>
            <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5">
              {receiveList.length} item{receiveList.length !== 1 ? "s" : ""}
              {totalCost > 0 && ` · ${formatKES(totalCost)} total`}
            </p>
          </div>
        </div>

        <div className="flex-1 overflow-y-auto px-5">
          {receiveList.length === 0 ? (
            <div className="flex flex-col items-center justify-center h-full py-16 text-[var(--pt-text-tertiary)]">
              <ScanLine size={32} strokeWidth={1.5} className="mb-2" />
              <p className="text-sm">Scan a product to start receiving</p>
            </div>
          ) : (
            receiveList.map((item, i) => (
              <ReceiveItemCard
                key={item.lineId}
                item={item}
                index={i}
                onRemove={() => removeLine(item.lineId)}
              />
            ))
          )}
        </div>

        <div className="px-5 py-4 bg-[var(--pt-muted)] border-t border-[var(--pt-border)] space-y-2 shrink-0">
          {totalCost > 0 && (
            <div className="flex justify-between text-sm text-[var(--pt-text-secondary)]">
              <span>Total value</span>
              <span className="font-semibold tabular-nums text-[var(--pt-text)]">{formatKES(totalCost)}</span>
            </div>
          )}
          <Button
            data-tour="receive-post"
            onClick={() => void postReceiving()}
            disabled={receiveList.length === 0 || posting}
            className="w-full h-11 gap-2 bg-[var(--pt-green)] hover:bg-[var(--pt-green-600)] text-white font-semibold"
          >
            <CheckCircle2 size={16} />
            {posting ? "Saving…" : "Save invoice & add to stock"}
            {receiveList.length > 0 && (
              <span className="ml-1 px-1.5 py-0.5 rounded-full bg-white/25 text-xs font-bold">
                {receiveList.length}
              </span>
            )}
          </Button>
        </div>
      </div>

      <LabelPrintDialog
        open={labelItems !== null}
        onOpenChange={(v) => !v && setLabelItems(null)}
        items={labelItems ?? []}
        labelSize={labelSize}
      />

      {/* "Add it now" for an unknown barcode — code, batch and expiry carried over */}
      <NewProductDialog
        open={newProductOpen}
        onOpenChange={setNewProductOpen}
        prefill={unknownCode ? {
          gtin: unknownCode.code,
          batchNumber: unknownCode.batch ?? undefined,
          expiryDate: unknownCode.expiry ? new Date(`${unknownCode.expiry}T12:00:00+03:00`) : undefined,
        } : undefined}
        branchId={branchId}
        suppliers={suppliers}
        onCreated={(product) => {
          setNewProductOpen(false)
          const from = unknownCode
          setUnknownCode(null)
          // Opening stock was received inside the form — don't add it twice.
          if ((product.stock_on_hand ?? 0) > 0) return
          selectProduct(product, from ?? undefined)
        }}
      />
    </div>
  )
}
