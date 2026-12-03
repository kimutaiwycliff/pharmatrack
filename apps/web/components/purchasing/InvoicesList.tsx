"use client"

import Link from "next/link"
import { useEffect, useState } from "react"
import { useInfiniteQuery } from "@tanstack/react-query"
import { AlertTriangle, ChevronRight, FileText, Loader2, Search } from "lucide-react"
import { LoadError } from "@/components/LoadError"
import { useDebounce } from "@/lib/hooks/useDebounce"
import { formatKES } from "@/lib/store/cartStore"
import type { InvoiceListRow } from "@/lib/purchasing/invoiceQueries"

// Supplier invoices tab of the Purchases page (ADR-025).

const PAGE = 30

const day = (d: string) =>
  new Date(`${d}T12:00:00+03:00`).toLocaleDateString("en-KE", { day: "numeric", month: "short", year: "numeric", timeZone: "Africa/Nairobi" })
const received = (iso: string) =>
  new Date(iso).toLocaleString("en-KE", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", timeZone: "Africa/Nairobi" })

/** Why an invoice is worth a second look; empty when it's fine. */
export function invoiceFlags(i: Pick<InvoiceListRow, "invoice_number" | "difference" | "uncosted_lines">): string[] {
  const out: string[] = []
  if (!i.invoice_number) out.push("No invoice number")
  if (i.difference != null) out.push(`Total ${i.difference > 0 ? "over" : "under"} items by ${formatKES(Math.abs(i.difference))}`)
  return out
}

export function InvoicesList({ branchId, ready, showBranch, params, setParams }: {
  branchId: string | null
  ready: boolean
  showBranch: boolean
  params: { q: string; from: string; to: string; flagged: string }
  setParams: (patch: Partial<{ q: string; from: string; to: string; flagged: string }>) => void
}) {
  const [raw, setRaw] = useState(params.q)
  const q = useDebounce(raw, 300)
  useEffect(() => {
    if (q !== params.q) setParams({ q })
  }, [q]) // eslint-disable-line react-hooks/exhaustive-deps -- only when the typed search settles

  const query = useInfiniteQuery<{ invoices: InvoiceListRow[]; total: number }>({
    queryKey: ["supplier-invoices", branchId, params.q, params.from, params.to, params.flagged],
    enabled: ready,
    initialPageParam: 0,
    queryFn: async ({ pageParam }) => {
      const sp = new URLSearchParams({ limit: String(PAGE), offset: String(pageParam) })
      if (branchId) sp.set("branch_id", branchId)
      if (params.q) sp.set("q", params.q)
      if (params.from) sp.set("from", params.from)
      if (params.to) sp.set("to", params.to)
      if (params.flagged) sp.set("flagged", "1")
      const res = await fetch(`/api/supplier-invoices?${sp}`)
      if (!res.ok) throw new Error("Failed to load invoices")
      return res.json() as Promise<{ invoices: InvoiceListRow[]; total: number }>
    },
    getNextPageParam: (last, pages) => {
      const n = pages.reduce((s, p) => s + p.invoices.length, 0)
      return n < last.total ? n : undefined
    },
  })
  const rows = query.data?.pages.flatMap((p) => p.invoices) ?? []
  const total = query.data?.pages[0]?.total ?? 0
  const filtered = !!(params.q || params.from || params.to || params.flagged)

  return (
    <div>
      <div className="flex flex-wrap items-center gap-2 mb-4">
        <div className="relative">
          <Search size={14} className="absolute left-2.5 top-1/2 -translate-y-1/2 text-[var(--pt-text-tertiary)]" />
          <input
            type="search"
            value={raw}
            onChange={(e) => setRaw(e.target.value)}
            placeholder="Invoice no., supplier or PO"
            aria-label="Search invoices"
            className="h-9 w-64 max-w-full rounded-lg border border-[var(--pt-border)] bg-[var(--pt-surface)] pl-8 pr-3 text-sm focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)]"
          />
        </div>
        <input type="date" aria-label="Invoice date from" value={params.from} onChange={(e) => setParams({ from: e.target.value })}
          className="h-9 rounded-lg border border-[var(--pt-border)] bg-[var(--pt-surface)] px-2.5 text-sm focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)]" />
        <span className="text-xs text-[var(--pt-text-tertiary)]">to</span>
        <input type="date" aria-label="Invoice date to" value={params.to} onChange={(e) => setParams({ to: e.target.value })}
          className="h-9 rounded-lg border border-[var(--pt-border)] bg-[var(--pt-surface)] px-2.5 text-sm focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)]" />
        <button
          type="button"
          aria-pressed={!!params.flagged}
          onClick={() => setParams({ flagged: params.flagged ? "" : "1" })}
          className={`h-9 px-3 rounded-lg border text-sm font-medium inline-flex items-center gap-1.5 transition-colors ${params.flagged
            ? "border-amber-300 bg-amber-50 text-amber-800 dark:bg-amber-500/15 dark:text-amber-200 dark:border-amber-500/40"
            : "border-[var(--pt-border)] text-[var(--pt-text-secondary)] hover:bg-[var(--pt-muted)]"}`}
        >
          <AlertTriangle size={13} /> Needs a look
        </button>
        {filtered && (
          <button type="button" onClick={() => { setRaw(""); setParams({ q: "", from: "", to: "", flagged: "" }) }}
            className="h-9 px-2 text-xs font-semibold text-[var(--pt-text-secondary)] hover:text-[var(--pt-text)]">
            Clear
          </button>
        )}
      </div>

      {query.isError && rows.length === 0 ? (
        <LoadError what="supplier invoices" onRetry={() => void query.refetch()} />
      ) : query.isLoading || !ready ? (
        <div className="space-y-2">
          {Array.from({ length: 5 }).map((_, i) => <div key={i} className="h-16 rounded-xl bg-[var(--pt-muted-strong)] animate-pulse" />)}
        </div>
      ) : rows.length === 0 ? (
        <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] flex flex-col items-center justify-center py-16 px-6 text-center">
          <FileText size={36} strokeWidth={1.5} className="text-[var(--pt-text-tertiary)] mb-3" />
          <p className="font-semibold">{filtered ? "No invoices match" : "No supplier invoices yet"}</p>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-1 max-w-sm">
            Every delivery you receive, against an order or through Receive stock, is saved here with its invoice number, items and total.
          </p>
          {!filtered && (
            <Link href="/inventory/receive" className="mt-4 text-sm font-semibold text-[var(--pt-green-700)] hover:underline">Receive a delivery</Link>
          )}
        </div>
      ) : (
        <>
          <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] overflow-hidden divide-y divide-[var(--pt-border)]">
            {rows.map((i) => {
              const flags = invoiceFlags(i)
              return (
                <Link key={i.id} href={`/purchase-orders/invoices/${i.id}`}
                  className="flex items-center gap-3 px-4 sm:px-5 py-3.5 hover:bg-[var(--pt-muted)]/60 transition-colors">
                  <div className="w-9 h-9 rounded-lg bg-[var(--pt-muted-strong)] flex items-center justify-center text-[var(--pt-text-secondary)] shrink-0">
                    <FileText size={16} />
                  </div>
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2 flex-wrap">
                      <span className="font-semibold text-sm font-mono">{i.invoice_number ?? "No number"}</span>
                      <span className="text-sm text-[var(--pt-text-secondary)] truncate">{i.supplier_name ?? "No supplier"}</span>
                      {flags.map((f) => (
                        <span key={f} className="inline-flex items-center gap-1 rounded px-1.5 h-5 text-[11px] font-semibold bg-amber-50 text-amber-800 border border-amber-200 dark:bg-amber-500/15 dark:text-amber-200 dark:border-amber-500/40">
                          <AlertTriangle size={10} /> {f}
                        </span>
                      ))}
                    </div>
                    <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5 truncate">
                      Dated {day(i.invoice_date)} · {i.line_count} item{i.line_count === 1 ? "" : "s"}
                      {i.po_number ? <> · <span className="font-mono">{i.po_number}</span></> : " · no order"}
                      {showBranch && i.branch_name ? ` · ${i.branch_name}` : ""}
                      {` · received ${received(i.received_at)}`}{i.received_by_name ? ` by ${i.received_by_name}` : ""}
                    </p>
                  </div>
                  {(i.invoice_total ?? i.lines_total) != null && (
                    <span className="text-sm font-semibold tabular-nums hidden sm:block">{formatKES((i.invoice_total ?? i.lines_total)!)}</span>
                  )}
                  <ChevronRight size={16} className="text-[var(--pt-text-tertiary)] shrink-0" />
                </Link>
              )
            })}
          </div>
          <div className="flex items-center justify-between mt-3 text-xs text-[var(--pt-text-tertiary)]">
            <span>Showing {rows.length} of {total}</span>
            {query.hasNextPage && (
              <button type="button" onClick={() => void query.fetchNextPage()} disabled={query.isFetchingNextPage}
                className="inline-flex items-center gap-1.5 h-8 px-3 rounded-lg border border-[var(--pt-border)] text-xs font-medium text-[var(--pt-text)] hover:bg-[var(--pt-muted)] disabled:opacity-60">
                {query.isFetchingNextPage && <Loader2 size={12} className="animate-spin" />} Load more
              </button>
            )}
          </div>
        </>
      )}
    </div>
  )
}
