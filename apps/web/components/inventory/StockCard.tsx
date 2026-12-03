"use client"

import Link from "next/link"
import { useState } from "react"
import { useInfiniteQuery } from "@tanstack/react-query"
import { ArrowLeft, Download, History, Loader2 } from "lucide-react"
import { SaleDetailSheet } from "@/components/sales/SaleDetailSheet"
import { DateRangePresets } from "@/components/DateRangePresets"
import { LoadError } from "@/components/LoadError"
import { useBranchScope } from "@/lib/hooks/useBranchScope"
import { useUrlParams } from "@/lib/hooks/useUrlParams"
import { KIND_LABEL, type MovementRow, type MovementSummary, type StockKind } from "@/lib/stock/kinds"

// The stock card (ADR-024): every movement of one product, newest first, with
// the running stock it left behind and a link back to what caused it.

interface MovementsResponse {
  product: { name: string; base_unit: string } | null
  summary: MovementSummary | null
  movements: MovementRow[]
  total: number
}

const PAGE = 50

/** Filter chips: the kinds people look for. "Other" rows always show under All. */
const FILTERS: Array<{ key: string; label: string; kinds: StockKind[] }> = [
  { key: "", label: "All", kinds: [] },
  { key: "in", label: "Received", kinds: ["receive", "import"] },
  { key: "sale", label: "Sold", kinds: ["sale"] },
  { key: "adjust", label: "Adjustments & stock takes", kinds: ["adjustment", "stock_take"] },
  { key: "other", label: "Unit changes & deletes", kinds: ["split", "delete", "edit", "other"] },
]

const KIND_STYLE: Record<StockKind, string> = {
  receive: "bg-[var(--pt-green-50)] text-[var(--pt-green-700)] border-[var(--pt-green-100)]",
  import: "bg-[var(--pt-green-50)] text-[var(--pt-green-700)] border-[var(--pt-green-100)]",
  sale: "bg-[var(--pt-muted)] text-[var(--pt-text)] border-[var(--pt-border)]",
  adjustment: "bg-[color-mix(in_oklab,var(--pt-amber)_14%,transparent)] text-[var(--pt-text)] border-[color-mix(in_oklab,var(--pt-amber)_35%,transparent)]",
  stock_take: "bg-[color-mix(in_oklab,var(--pt-amber)_14%,transparent)] text-[var(--pt-text)] border-[color-mix(in_oklab,var(--pt-amber)_35%,transparent)]",
  split: "bg-[var(--pt-muted)] text-[var(--pt-text-secondary)] border-[var(--pt-border)]",
  edit: "bg-[var(--pt-muted)] text-[var(--pt-text-secondary)] border-[var(--pt-border)]",
  delete: "bg-[var(--pt-red-50)] text-[var(--pt-red)] border-[color-mix(in_oklab,var(--pt-red)_25%,transparent)]",
  other: "bg-[var(--pt-muted)] text-[var(--pt-text-secondary)] border-[var(--pt-border)]",
}

function when(iso: string) {
  return new Date(iso).toLocaleString("en-KE", {
    day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit", timeZone: "Africa/Nairobi",
  })
}

function expiry(d: string | null) {
  if (!d) return null
  return new Date(`${d}T00:00:00`).toLocaleDateString("en-KE", { month: "short", year: "numeric" })
}

function signed(n: number) {
  return `${n > 0 ? "+" : n < 0 ? "−" : ""}${Math.abs(n).toLocaleString("en-KE")}`
}

/** Where a row came from, as a link when there's a page for it. */
function Source({ m, onSale }: { m: MovementRow; onSale: (id: string) => void }) {
  const ref = m.source_ref
  if (m.source_type === "sale" && m.source_id) {
    return (
      <button type="button" onClick={() => onSale(m.source_id!)} className="font-medium text-[var(--pt-green-700)] hover:underline tabular-nums">
        Receipt {ref ?? ""}
      </button>
    )
  }
  if (m.source_type === "supplier_invoice" && m.source_id) {
    return <Link href={`/purchase-orders/invoices/${m.source_id}`} className="font-medium text-[var(--pt-green-700)] hover:underline">Invoice {ref ?? ""}</Link>
  }
  if (m.source_type === "purchase_order" && m.source_id) {
    return <Link href={`/purchase-orders/${m.source_id}`} className="font-medium text-[var(--pt-green-700)] hover:underline">{ref ?? "Purchase order"}</Link>
  }
  if (m.source_type === "stock_count" && m.source_id) {
    return <Link href={`/inventory/stock-take/${m.source_id}`} className="font-medium text-[var(--pt-green-700)] hover:underline">{ref ?? "Stock take"}</Link>
  }
  if (m.source_type === "stock_adjustment" && ref) {
    return <span className="text-[var(--pt-text-secondary)]">{ref.replace(/_/g, " ")}</span>
  }
  return ref ? <span className="text-[var(--pt-text-secondary)]">{ref}</span> : null
}

function Tile({ label, value, sub, tone }: { label: string; value: string; sub?: string; tone?: "in" | "out" | "strong" }) {
  const color = tone === "in" ? "text-[var(--pt-green-700)]" : tone === "out" ? "text-[var(--pt-red)]" : "text-[var(--pt-text)]"
  return (
    <div className={`rounded-xl border border-[var(--pt-border)] px-4 py-3 ${tone === "strong" ? "bg-[var(--pt-muted)]" : "bg-[var(--pt-surface)]"}`}>
      <p className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">{label}</p>
      <p className={`text-xl font-bold tabular-nums mt-0.5 ${color}`}>{value}</p>
      {sub && <p className="text-xs text-[var(--pt-text-tertiary)] mt-0.5">{sub}</p>}
    </div>
  )
}

export function StockCard({ productId }: { productId: string }) {
  const { branchId, ready, label: branchLabel, isAll } = useBranchScope()
  // Empty from/to = all time. Filters live in the URL so an audit view can be shared.
  const [params, setParams] = useUrlParams({ from: "", to: "", f: "" })
  const filter = FILTERS.find((x) => x.key === params.f) ?? FILTERS[0]!
  const [saleId, setSaleId] = useState<string | null>(null)

  const qs = (offset: number, format?: "csv") => {
    const p = new URLSearchParams({ product_id: productId, limit: String(PAGE), offset: String(offset) })
    if (branchId) p.set("branch_id", branchId)
    if (params.from) p.set("from", params.from)
    if (params.to) p.set("to", params.to)
    for (const k of filter.kinds) p.append("kind", k)
    if (format) p.set("format", format)
    return p.toString()
  }

  const query = useInfiniteQuery<MovementsResponse>({
    queryKey: ["stock-card", productId, branchId, params.from, params.to, filter.key],
    queryFn: async ({ pageParam }) => {
      const res = await fetch(`/api/inventory/movements?${qs(pageParam as number)}`)
      if (!res.ok) throw new Error("Failed to load the stock card")
      return res.json() as Promise<MovementsResponse>
    },
    initialPageParam: 0,
    getNextPageParam: (last, pages) => {
      const loaded = pages.reduce((n, p) => n + p.movements.length, 0)
      return loaded < last.total ? loaded : undefined
    },
    enabled: ready,
    staleTime: 15_000,
  })

  const first = query.data?.pages[0]
  const rows = query.data?.pages.flatMap((p) => p.movements) ?? []
  const s = first?.summary
  const unit = first?.product?.base_unit ?? "units"
  const period = params.from || params.to

  return (
    <div>
      <Link href="/inventory" className="inline-flex items-center gap-1.5 text-xs font-semibold text-[var(--pt-text-secondary)] hover:text-[var(--pt-text)] mb-3">
        <ArrowLeft size={13} /> Inventory
      </Link>

      <div className="flex flex-wrap items-start justify-between gap-3 mb-5">
        <div>
          <p className="text-xs font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)] flex items-center gap-1.5">
            <History size={12} /> Stock card · {branchLabel}
          </p>
          <h1 className="text-2xl font-bold tracking-tight mt-0.5">{first?.product?.name ?? (query.isLoading ? "Loading…" : "Product")}</h1>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-0.5">
            Every change to this product&rsquo;s stock: who, when, and what caused it. Quantities in {unit}.
          </p>
        </div>
        <a
          href={`/api/inventory/movements?${qs(0, "csv")}`}
          className="inline-flex items-center gap-1.5 h-9 px-3 rounded-lg border border-[var(--pt-border)] text-sm font-medium hover:bg-[var(--pt-muted)]"
        >
          <Download size={14} /> Export CSV
        </a>
      </div>

      {s && (
        <div className="grid grid-cols-2 md:grid-cols-4 gap-3 mb-5">
          <Tile label={period ? "Opening stock" : "Started at"} value={s.opening.toLocaleString("en-KE")} sub={period && params.from ? `before ${params.from}` : undefined} />
          <Tile label="Added" value={signed(s.added)} tone="in" sub="received, imported, counted up" />
          <Tile label="Removed" value={signed(-s.removed)} tone="out" sub={`${s.sold.toLocaleString("en-KE")} sold`} />
          <Tile
            label={period ? "Closing stock" : "In stock now"}
            value={s.closing.toLocaleString("en-KE")}
            tone="strong"
            sub={period && s.closing !== s.current ? `${s.current.toLocaleString("en-KE")} now` : undefined}
          />
        </div>
      )}

      <div className="flex flex-col gap-3 mb-4">
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => setParams({ from: "", to: "" })}
            className={`h-8 px-3 rounded-full border text-xs font-medium transition-colors ${!period ? "bg-[var(--pt-text)] text-[var(--pt-bg)] border-[var(--pt-text)]" : "bg-[var(--pt-surface)] text-[var(--pt-text-secondary)] border-[var(--pt-border)] hover:bg-[var(--pt-muted)]"}`}
          >
            All time
          </button>
          <DateRangePresets value={{ from: params.from, to: params.to }} onChange={(r) => setParams(r)} />
          <div className="flex items-center gap-1.5">
            <input type="date" aria-label="From date" value={params.from} onChange={(e) => setParams({ from: e.target.value })}
              className="h-8 rounded-lg border border-[var(--pt-border)] px-2 text-xs focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)]" />
            <span className="text-xs text-[var(--pt-text-tertiary)]">to</span>
            <input type="date" aria-label="To date" value={params.to} onChange={(e) => setParams({ to: e.target.value })}
              className="h-8 rounded-lg border border-[var(--pt-border)] px-2 text-xs focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)]" />
          </div>
        </div>
        <div className="flex flex-wrap gap-1.5" role="group" aria-label="Show">
          {FILTERS.map((x) => (
            <button
              key={x.key || "all"}
              type="button"
              aria-pressed={filter.key === x.key}
              onClick={() => setParams({ f: x.key })}
              className={`h-7 px-2.5 rounded-md text-xs font-medium border transition-colors ${filter.key === x.key ? "bg-[var(--pt-green-50)] text-[var(--pt-green-700)] border-[var(--pt-green-100)]" : "bg-transparent text-[var(--pt-text-secondary)] border-transparent hover:bg-[var(--pt-muted)]"}`}
            >
              {x.label}
            </button>
          ))}
        </div>
      </div>

      {query.isError && !first ? (
        <LoadError what="the stock card" onRetry={() => void query.refetch()} />
      ) : query.isLoading || !ready ? (
        <div className="flex items-center gap-2 text-sm text-[var(--pt-text-tertiary)] py-10 justify-center">
          <Loader2 size={15} className="animate-spin" /> Loading movements…
        </div>
      ) : rows.length === 0 ? (
        <div className="rounded-xl border border-dashed border-[var(--pt-border)] py-12 text-center">
          <p className="text-sm font-medium">No stock movements {period || filter.key ? "match these filters" : "yet"}</p>
          <p className="text-xs text-[var(--pt-text-tertiary)] mt-1">Receiving, selling, adjusting or counting this product shows up here.</p>
        </div>
      ) : (
        <>
          {/* Desktop: ledger table */}
          <div className="hidden md:block rounded-xl border border-[var(--pt-border)] overflow-hidden bg-[var(--pt-surface)]">
            <table className="w-full text-sm">
              <thead className="bg-[var(--pt-muted)] text-[11px] uppercase tracking-wide text-[var(--pt-text-tertiary)]">
                <tr>
                  <th className="text-left font-semibold px-4 py-2.5">When</th>
                  <th className="text-left font-semibold px-3 py-2.5">What</th>
                  <th className="text-left font-semibold px-3 py-2.5">Batch</th>
                  <th className="text-right font-semibold px-3 py-2.5">Change</th>
                  <th className="text-right font-semibold px-3 py-2.5" title="This batch, before → after">Batch qty</th>
                  <th className="text-right font-semibold px-3 py-2.5" title={`Total ${isAll ? "across branches" : "at this branch"} after this change`}>Stock after</th>
                  <th className="text-left font-semibold px-4 py-2.5">By</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--pt-border)]">
                {rows.map((m) => (
                  <tr key={m.id} className="align-top hover:bg-[var(--pt-muted)]/40">
                    <td className="px-4 py-2.5 whitespace-nowrap tabular-nums text-[var(--pt-text-secondary)]">
                      {when(m.created_at)}
                      {isAll && m.branch_name && <p className="text-[11px] text-[var(--pt-text-tertiary)]">{m.branch_name}</p>}
                    </td>
                    <td className="px-3 py-2.5">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className={`inline-flex h-5 items-center rounded px-1.5 text-[11px] font-semibold border ${KIND_STYLE[m.kind] ?? KIND_STYLE.other}`}>
                          {KIND_LABEL[m.kind] ?? m.kind}
                        </span>
                        <Source m={m} onSale={setSaleId} />
                        {m.backfilled && (
                          <span className="text-[11px] text-[var(--pt-text-tertiary)]" title="Rebuilt from records made before the stock card existed">rebuilt</span>
                        )}
                      </div>
                      {m.note && <p className="text-xs text-[var(--pt-text-tertiary)] mt-1 max-w-[42ch]">{m.note}</p>}
                    </td>
                    <td className="px-3 py-2.5 whitespace-nowrap">
                      <span className="font-mono text-xs">{m.batch_number ?? "—"}</span>
                      {expiry(m.expiry_date) && <p className="text-[11px] text-[var(--pt-text-tertiary)]">exp {expiry(m.expiry_date)}</p>}
                    </td>
                    <td className={`px-3 py-2.5 text-right font-bold tabular-nums ${m.quantity_delta < 0 ? "text-[var(--pt-red)]" : "text-[var(--pt-green-700)]"}`}>
                      {signed(m.quantity_delta)}
                    </td>
                    <td className="px-3 py-2.5 text-right tabular-nums text-[var(--pt-text-secondary)] whitespace-nowrap">
                      {m.quantity_before} → {m.quantity_after}
                    </td>
                    <td className="px-3 py-2.5 text-right tabular-nums font-semibold">{m.balance_after.toLocaleString("en-KE")}</td>
                    <td className="px-4 py-2.5 text-[var(--pt-text-secondary)]">{m.actor_name ?? "—"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {/* Mobile: one card per movement */}
          <ul className="md:hidden flex flex-col gap-2">
            {rows.map((m) => (
              <li key={m.id} className="rounded-xl border border-[var(--pt-border)] bg-[var(--pt-surface)] px-4 py-3">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className={`inline-flex h-5 items-center rounded px-1.5 text-[11px] font-semibold border ${KIND_STYLE[m.kind] ?? KIND_STYLE.other}`}>
                        {KIND_LABEL[m.kind] ?? m.kind}
                      </span>
                      <span className="text-sm"><Source m={m} onSale={setSaleId} /></span>
                    </div>
                    <p className="text-xs text-[var(--pt-text-tertiary)] mt-1">
                      {when(m.created_at)}{m.actor_name ? ` · ${m.actor_name}` : ""}{isAll && m.branch_name ? ` · ${m.branch_name}` : ""}
                    </p>
                    <p className="text-xs text-[var(--pt-text-tertiary)]">
                      Batch <span className="font-mono">{m.batch_number ?? "—"}</span>{expiry(m.expiry_date) ? ` · exp ${expiry(m.expiry_date)}` : ""}
                      {m.backfilled ? " · rebuilt" : ""}
                    </p>
                    {m.note && <p className="text-xs text-[var(--pt-text-tertiary)] mt-1">{m.note}</p>}
                  </div>
                  <div className="text-right shrink-0">
                    <p className={`text-base font-bold tabular-nums ${m.quantity_delta < 0 ? "text-[var(--pt-red)]" : "text-[var(--pt-green-700)]"}`}>{signed(m.quantity_delta)}</p>
                    <p className="text-[11px] text-[var(--pt-text-tertiary)] tabular-nums">stock {m.balance_after.toLocaleString("en-KE")}</p>
                  </div>
                </div>
              </li>
            ))}
          </ul>

          <div className="flex items-center justify-between mt-4 text-xs text-[var(--pt-text-tertiary)]">
            <span>Showing {rows.length.toLocaleString("en-KE")} of {(first?.total ?? 0).toLocaleString("en-KE")}</span>
            {query.hasNextPage && (
              <button
                type="button"
                onClick={() => void query.fetchNextPage()}
                disabled={query.isFetchingNextPage}
                className="inline-flex items-center gap-1.5 h-8 px-3 rounded-lg border border-[var(--pt-border)] text-xs font-medium text-[var(--pt-text)] hover:bg-[var(--pt-muted)] disabled:opacity-60"
              >
                {query.isFetchingNextPage && <Loader2 size={12} className="animate-spin" />} Load older
              </button>
            )}
          </div>
        </>
      )}

      <SaleDetailSheet saleId={saleId} onClose={() => setSaleId(null)} />
    </div>
  )
}
