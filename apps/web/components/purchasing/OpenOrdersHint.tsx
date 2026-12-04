"use client"

import Link from "next/link"
import { useQuery } from "@tanstack/react-query"
import { ClipboardList, ChevronRight } from "lucide-react"
import { useCan } from "@/lib/store/sessionStore"
import type { PurchaseOrderDTO } from "@/lib/purchasing/serialize"

const day = (iso: string) => new Date(iso).toLocaleDateString("en-KE", { day: "numeric", month: "short", timeZone: "Africa/Nairobi" })

/**
 * On Receive stock: if this delivery was ordered, receive it against the order
 * instead, so its drugs, quantities and costs come filled in. Shows the open
 * orders of the chosen supplier (or of every supplier until one is chosen).
 */
export function OpenOrdersHint({ branchId, supplierId }: { branchId: string; supplierId: string }) {
  const canReceiveOrders = useCan("purchasing.receive")
  const { data } = useQuery<{ orders: PurchaseOrderDTO[] }>({
    queryKey: ["purchase-orders", "open", branchId],
    enabled: canReceiveOrders && !!branchId,
    staleTime: 60_000,
    queryFn: async () => {
      const qs = new URLSearchParams({ status: "open", branch_id: branchId })
      const res = await fetch(`/api/purchase-orders?${qs}`)
      return res.ok ? (res.json() as Promise<{ orders: PurchaseOrderDTO[] }>) : { orders: [] }
    },
  })
  const orders = (data?.orders ?? [])
    .filter((o) => !supplierId || o.supplier_id === supplierId)
    // Sent orders first: those are the deliveries actually expected.
    .sort((a, b) => Number(a.status === "draft") - Number(b.status === "draft"))
  if (!canReceiveOrders || orders.length === 0) return null
  const shown = orders.slice(0, 3)

  return (
    <div className="rounded-lg border border-[var(--pt-green)]/40 bg-[var(--pt-green-50)] px-3.5 py-3">
      <p className="text-sm font-semibold flex items-center gap-2">
        <ClipboardList size={15} className="text-[var(--pt-green-600)]" />
        {supplierId ? "This supplier has an open order" + (orders.length > 1 ? "s" : "") : "Is this delivery from an order?"}
      </p>
      <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5 mb-2">
        Receive it against the order: the drugs, quantities and costs are filled in for you.
      </p>
      <div className="space-y-1">
        {shown.map((o) => (
          <Link key={o.id} href={`/purchase-orders/${o.id}?receive=1`}
            className="flex items-center gap-2 rounded-md bg-[var(--pt-surface)] border border-[var(--pt-border)] px-3 py-2 text-sm hover:border-[var(--pt-green)]">
            <span className="font-mono font-semibold">{o.po_number}</span>
            <span className="min-w-0 truncate text-[var(--pt-text-secondary)]">
              {supplierId ? "" : `${o.supplier_name ?? "No supplier"} · `}{o.item_count} item{o.item_count === 1 ? "" : "s"}
              {o.status === "partially_received" ? " · part received" : o.status === "draft" ? " · draft" : o.sent_at ? ` · sent ${day(o.sent_at)}` : ""}
            </span>
            <span className="ml-auto shrink-0 flex items-center gap-0.5 text-xs font-semibold text-[var(--pt-green-700)]">Receive <ChevronRight size={13} /></span>
          </Link>
        ))}
        {orders.length > shown.length && (
          <Link href="/purchase-orders" className="block text-xs font-semibold text-[var(--pt-green-700)] hover:underline pt-1">
            See all {orders.length} open orders
          </Link>
        )}
      </div>
    </div>
  )
}
