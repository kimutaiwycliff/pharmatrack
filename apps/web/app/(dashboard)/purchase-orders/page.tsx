"use client"

import { useState } from "react"
import Link from "next/link"
import { useRouter } from "next/navigation"
import { useQuery } from "@tanstack/react-query"
import { ClipboardCheck, Sparkles, Truck, ChevronRight, PackagePlus, PackageCheck } from "lucide-react"
import { Button } from "@/components/ui/button"
import { PoStatusBadge } from "@/components/purchasing/PoStatusBadge"
import { useBranchScope } from "@/lib/hooks/useBranchScope"
import { useCan } from "@/lib/store/sessionStore"
import { formatKES } from "@/lib/store/cartStore"
import type { PurchaseOrderDTO } from "@/lib/purchasing/serialize"
import { LoadError } from "@/components/LoadError"
import { InvoicesList } from "@/components/purchasing/InvoicesList"
import { useUrlParams } from "@/lib/hooks/useUrlParams"

const TABS = [
  { key: "orders", label: "Orders" },
  { key: "invoices", label: "Supplier invoices" },
] as const

const FILTERS = [
  { key: "open", label: "Open" },
  { key: "draft", label: "Drafts" },
  { key: "sent", label: "Sent" },
  { key: "partially_received", label: "Partly received" },
  { key: "received", label: "Received" },
  { key: "cancelled", label: "Cancelled" },
  { key: "all", label: "All" },
] as const

const day = (iso: string | null) =>
  iso ? new Date(iso).toLocaleDateString("en-KE", { timeZone: "Africa/Nairobi", day: "numeric", month: "short" }) : "—"

export default function PurchaseOrdersPage() {
  const router = useRouter()
  const { branchId, ready, isAll } = useBranchScope()
  const canManage = useCan("purchasing.manage")
  const canReceive = useCan("stock.receive")
  const canReceiveOrders = useCan("purchasing.receive")
  const [filter, setFilter] = useState<(typeof FILTERS)[number]["key"]>("open")
  // Tab + invoice filters live in the URL so an invoice search can be shared.
  const [params, setParams] = useUrlParams({ tab: "orders", q: "", from: "", to: "", flagged: "" })
  const tab = params.tab === "invoices" ? "invoices" : "orders"

  const { data, isLoading, isLoadingError, refetch } = useQuery<{ orders: PurchaseOrderDTO[] }>({
    queryKey: ["purchase-orders", branchId, filter],
    enabled: ready && tab === "orders",
    queryFn: async () => {
      const qs = new URLSearchParams({ status: filter, ...(branchId ? { branch_id: branchId } : {}) })
      const res = await fetch(`/api/purchase-orders?${qs}`)
      if (!res.ok) throw new Error("Failed to load purchase orders")
      return res.json() as Promise<{ orders: PurchaseOrderDTO[] }>
    },
  })
  const orders = data?.orders ?? []

  return (
    <div>
      <div className="flex flex-wrap items-start justify-between gap-3 mb-6">
        <div>
          <h1 className="text-2xl font-bold tracking-tight">Purchases</h1>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-0.5">
            Plan restocks, send orders to suppliers, and keep every supplier invoice that came in.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          {canReceive && (
            <Button variant="outline" onClick={() => router.push("/inventory/receive")} className="gap-2">
              <PackagePlus size={15} /> Receive without an order
            </Button>
          )}
          {canManage && (
            <Button onClick={() => router.push("/purchase-orders/new")} className="gap-2">
              <Sparkles size={15} /> Restock planner
            </Button>
          )}
        </div>
      </div>

      <div role="tablist" aria-label="Purchases" className="flex gap-5 border-b border-[var(--pt-border)] mb-4">
        {TABS.map((t) => (
          <button
            key={t.key}
            role="tab"
            aria-selected={tab === t.key}
            onClick={() => setParams({ tab: t.key })}
            className={`-mb-px pb-2.5 text-sm font-semibold border-b-2 transition-colors ${tab === t.key
              ? "border-[var(--pt-green)] text-[var(--pt-text)]"
              : "border-transparent text-[var(--pt-text-secondary)] hover:text-[var(--pt-text)]"}`}
          >
            {t.label}
          </button>
        ))}
      </div>

      {tab === "invoices" ? (
        <InvoicesList
          branchId={branchId}
          ready={ready}
          showBranch={isAll}
          params={{ q: params.q, from: params.from, to: params.to, flagged: params.flagged }}
          setParams={setParams}
        />
      ) : (<>
      <div className="flex gap-1 mb-4 overflow-x-auto -mx-4 px-4 sm:mx-0 sm:px-0">
        {FILTERS.map((f) => (
          <button
            key={f.key}
            onClick={() => setFilter(f.key)}
            className={`px-3 py-1.5 rounded-full text-xs font-semibold whitespace-nowrap transition-colors ${
              filter === f.key
                ? "bg-[var(--pt-green)] text-white"
                : "bg-[var(--pt-muted)] text-[var(--pt-text-secondary)] hover:bg-[var(--pt-muted-strong)]"
            }`}
          >
            {f.label}
          </button>
        ))}
      </div>

      {isLoadingError ? (
        <LoadError what="purchase orders" onRetry={refetch} />
      ) : isLoading || !ready ? (
        <div className="space-y-2">
          {Array.from({ length: 5 }).map((_, i) => <div key={i} className="h-16 rounded-xl bg-[var(--pt-muted-strong)] animate-pulse" />)}
        </div>
      ) : orders.length === 0 ? (
        <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] flex flex-col items-center justify-center py-16 px-6 text-center">
          <ClipboardCheck size={36} strokeWidth={1.5} className="text-[var(--pt-text-tertiary)] mb-3" />
          <p className="font-semibold">No {filter === "all" ? "" : FILTERS.find((f) => f.key === filter)!.label.toLowerCase() + " "}purchase orders</p>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-1 max-w-sm">
            The restock planner looks at what&apos;s running low and how fast it sells, then drafts an order per supplier with a budget.
          </p>
          {canManage && (
            <Button className="mt-4 gap-2" onClick={() => router.push("/purchase-orders/new")}>
              <Sparkles size={15} /> Open restock planner
            </Button>
          )}
        </div>
      ) : (
        <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] overflow-hidden divide-y divide-[var(--pt-border)]">
          {orders.map((o) => (
            <div key={o.id} className="flex items-center hover:bg-[var(--pt-muted)]/60 transition-colors">
            <Link
              href={`/purchase-orders/${o.id}`}
              className="flex-1 min-w-0 flex items-center gap-3 pl-4 sm:pl-5 pr-2 py-3.5"
            >
              <div className="w-9 h-9 rounded-lg bg-[var(--pt-muted-strong)] flex items-center justify-center text-[var(--pt-text-secondary)] shrink-0">
                <Truck size={16} />
              </div>
              <div className="min-w-0 flex-1">
                <div className="flex items-center gap-2 flex-wrap">
                  <span className="font-semibold text-sm">{o.supplier_name ?? "No supplier"}</span>
                  <PoStatusBadge status={o.status} />
                </div>
                <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5 truncate">
                  <span className="font-mono">{o.po_number}</span>
                  {o.invoice_number ? <> · inv <span className="font-mono">{o.invoice_number}</span></> : null} · {o.item_count} item{o.item_count === 1 ? "" : "s"}
                  {isAll && o.branch_name ? ` · ${o.branch_name}` : ""} · created {day(o.created_at)}
                  {o.expected_date && o.status !== "received" ? ` · due ${day(o.expected_date)}` : ""}
                </p>
              </div>
              {o.total != null && <span className="text-sm font-semibold tabular-nums hidden sm:block">{formatKES(o.total)}</span>}
              {!(canReceiveOrders && (o.status === "sent" || o.status === "partially_received")) && (
                <ChevronRight size={16} className="text-[var(--pt-text-tertiary)] shrink-0" />
              )}
            </Link>
            {/* Delivery at the door: straight into checking it in, drugs filled from the order. */}
            {canReceiveOrders && (o.status === "sent" || o.status === "partially_received") && (
              <Link href={`/purchase-orders/${o.id}?receive=1`}
                className="mr-3 sm:mr-4 shrink-0 inline-flex items-center gap-1.5 h-8 px-3 rounded-lg border border-[var(--pt-border)] bg-[var(--pt-surface)] text-xs font-semibold text-[var(--pt-green-700)] hover:border-[var(--pt-green)]">
                <PackageCheck size={14} /> Receive
              </Link>
            )}
            </div>
          ))}
        </div>
      )}
      </>)}
    </div>
  )
}
