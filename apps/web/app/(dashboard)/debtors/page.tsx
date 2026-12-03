"use client"

import Link from "next/link"
import { useState } from "react"
import { useInfiniteQuery } from "@tanstack/react-query"
import { ChevronRight, Download, Loader2, NotebookPen, Search } from "lucide-react"
import { LoadError } from "@/components/LoadError"
import { useDebounce } from "@/lib/hooks/useDebounce"
import { formatKES } from "@/lib/store/cartStore"
import type { DebtorRow } from "@/lib/credit/queries"

// Debtors (ADR-026): who owes the pharmacy money from sales on credit.

const PAGE = 50

const ago = (iso: string | null) => {
  if (!iso) return null
  const days = Math.floor((Date.now() - new Date(iso).getTime()) / 86_400_000)
  if (days <= 0) return "today"
  if (days === 1) return "yesterday"
  if (days < 60) return `${days} days ago`
  return new Date(iso).toLocaleDateString("en-KE", { day: "numeric", month: "short", year: "numeric", timeZone: "Africa/Nairobi" })
}

export default function DebtorsPage() {
  const [raw, setRaw] = useState("")
  const q = useDebounce(raw.trim(), 300)
  const [show, setShow] = useState<"owing" | "all">("owing")

  const query = useInfiniteQuery<{ debtors: DebtorRow[]; total: number; outstanding: number }>({
    queryKey: ["debtors", q, show],
    initialPageParam: 0,
    queryFn: async ({ pageParam }) => {
      const sp = new URLSearchParams({ show, limit: String(PAGE), offset: String(pageParam) })
      if (q) sp.set("q", q)
      const res = await fetch(`/api/debtors?${sp}`)
      if (!res.ok) throw new Error("Failed to load debtors")
      return res.json() as Promise<{ debtors: DebtorRow[]; total: number; outstanding: number }>
    },
    getNextPageParam: (last, pages) => {
      const n = pages.reduce((s, p) => s + p.debtors.length, 0)
      return n < last.total ? n : undefined
    },
  })
  const rows = query.data?.pages.flatMap((p) => p.debtors) ?? []
  const first = query.data?.pages[0]
  const csvHref = `/api/debtors?${new URLSearchParams({ show, format: "csv", ...(q ? { q } : {}) })}`

  return (
    <div>
      <div className="flex flex-wrap items-end justify-between gap-3 mb-5">
        <div>
          <h1 className="text-2xl font-bold tracking-tight">Debtors</h1>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-0.5">Customers who took goods on credit and still owe.</p>
        </div>
        <a href={csvHref} className="inline-flex items-center gap-1.5 h-9 px-3 rounded-lg border border-[var(--pt-border)] text-sm font-medium hover:bg-[var(--pt-muted)]">
          <Download size={14} /> CSV
        </a>
      </div>

      {show === "owing" && !q && first && (
        <div className="grid grid-cols-2 gap-3 mb-5 max-w-md">
          <div className="rounded-xl border border-[var(--pt-border)] bg-[var(--pt-surface)] px-4 py-3">
            <p className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">Owed to you</p>
            <p className="text-xl font-bold tabular-nums mt-0.5">{formatKES(first.outstanding)}</p>
          </div>
          <div className="rounded-xl border border-[var(--pt-border)] bg-[var(--pt-surface)] px-4 py-3">
            <p className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">Customers owing</p>
            <p className="text-xl font-bold tabular-nums mt-0.5">{first.total}</p>
          </div>
        </div>
      )}

      <div className="flex flex-wrap items-center gap-2 mb-4">
        <div className="relative">
          <Search size={14} className="absolute left-2.5 top-1/2 -translate-y-1/2 text-[var(--pt-text-tertiary)]" />
          <input
            type="search"
            value={raw}
            onChange={(e) => setRaw(e.target.value)}
            placeholder="Name or phone"
            aria-label="Search debtors"
            className="h-9 w-64 max-w-full rounded-lg border border-[var(--pt-border)] bg-[var(--pt-surface)] pl-8 pr-3 text-sm focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)]"
          />
        </div>
        <div className="inline-flex rounded-lg border border-[var(--pt-border)] p-0.5" role="tablist">
          {(["owing", "all"] as const).map((k) => (
            <button key={k} type="button" role="tab" aria-selected={show === k} onClick={() => setShow(k)}
              className={`h-8 px-3 rounded-md text-sm font-medium transition-colors ${show === k ? "bg-[var(--pt-muted-strong)] text-[var(--pt-text)]" : "text-[var(--pt-text-secondary)] hover:text-[var(--pt-text)]"}`}>
              {k === "owing" ? "Owing" : "Everyone"}
            </button>
          ))}
        </div>
      </div>

      {query.isError && rows.length === 0 ? (
        <LoadError what="debtors" onRetry={() => void query.refetch()} />
      ) : query.isLoading ? (
        <div className="space-y-2">
          {Array.from({ length: 5 }).map((_, i) => <div key={i} className="h-16 rounded-xl bg-[var(--pt-muted-strong)] animate-pulse" />)}
        </div>
      ) : rows.length === 0 ? (
        <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] flex flex-col items-center justify-center py-16 px-6 text-center">
          <NotebookPen size={36} strokeWidth={1.5} className="text-[var(--pt-text-tertiary)] mb-3" />
          <p className="font-semibold">{q ? "No customers match" : show === "owing" ? "Nobody owes you anything" : "No credit sales yet"}</p>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-1 max-w-sm">
            Sales on credit appear here with the customer&apos;s name and phone. Record their payments from their statement.
          </p>
        </div>
      ) : (
        <>
          <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] overflow-hidden divide-y divide-[var(--pt-border)]">
            {rows.map((d) => (
              <Link key={d.customer_id} href={`/debtors/${d.customer_id}`}
                className="flex items-center gap-3 px-4 sm:px-5 py-3.5 hover:bg-[var(--pt-muted)]/60 transition-colors">
                <div className="min-w-0 flex-1">
                  <p className="font-semibold text-sm truncate">{d.full_name}</p>
                  <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5 truncate">
                    <span className="tabular-nums">{d.phone ?? "No phone"}</span>
                    {` · ${d.credit_sales} credit sale${d.credit_sales === 1 ? "" : "s"}`}
                    {d.last_payment_at ? ` · last paid ${ago(d.last_payment_at)}` : " · no payments yet"}
                  </p>
                </div>
                <div className="text-right">
                  <p className={`text-sm font-bold tabular-nums ${d.balance > 0 ? "text-amber-700 dark:text-amber-300" : "text-[var(--pt-text-secondary)]"}`}>
                    {d.balance > 0 ? formatKES(d.balance) : "Paid up"}
                  </p>
                  {d.last_credit_at && <p className="text-[11px] text-[var(--pt-text-tertiary)]">took {ago(d.last_credit_at)}</p>}
                </div>
                <ChevronRight size={16} className="text-[var(--pt-text-tertiary)] shrink-0" />
              </Link>
            ))}
          </div>
          <div className="flex items-center justify-between mt-3 text-xs text-[var(--pt-text-tertiary)]">
            <span>Showing {rows.length} of {first?.total ?? rows.length}</span>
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
