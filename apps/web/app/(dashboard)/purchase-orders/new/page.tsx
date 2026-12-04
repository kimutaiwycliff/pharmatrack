"use client"

import { useMemo, useState } from "react"
import { useRouter } from "next/navigation"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { toast } from "sonner"
import { ArrowLeft, Check, ChevronDown, Loader2, Plus, Search, Sparkles, Trash2, Truck, Minus, Info } from "lucide-react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { useBranchScope } from "@/lib/hooks/useBranchScope"
import { useDebounce } from "@/lib/hooks/useDebounce"
import { useCan } from "@/lib/store/sessionStore"
import { useUIStore } from "@/lib/store/uiStore"
import { formatKES } from "@/lib/store/cartStore"
import type { RestockSuggestion } from "@/lib/purchasing/serialize"
import type { ProductWithStock } from "@pharmatrack/types"
import { useIdempotencyKey } from "@/lib/api/useIdempotencyKey"
import { useSuppliers } from "@/lib/hooks/useSuppliers"
import { START_OPTIONS, tickedByDefault, useStartWith, type StartWith } from "@/lib/purchasing/restockSelection"

interface Line {
  product_id: string
  name: string
  strength: string | null
  base_unit: string
  pack_label: string | null
  units_per_pack: number
  packs: number
  cost: number | null // per pack
  supplier_id: string | null
  included: boolean
  hint: string | null
  reason: RestockSuggestion["reason"] | "manual"
}

const REASON: Record<Line["reason"], { label: string; cls: string }> = {
  out_of_stock: { label: "Out of stock", cls: "bg-red-50 dark:bg-red-500/15 text-red-700 dark:text-red-300" },
  low_stock: { label: "Low", cls: "bg-amber-50 dark:bg-amber-500/15 text-amber-700 dark:text-amber-300" },
  demand: { label: "Selling fast", cls: "bg-blue-50 dark:bg-blue-500/15 text-blue-700 dark:text-blue-300" },
  manual: { label: "Added", cls: "bg-[var(--pt-muted-strong)] text-[var(--pt-text-secondary)]" },
}

const NO_SUPPLIER = "__none__"
const selectCls = "h-9 rounded-lg border border-[var(--pt-border)] px-2 bg-[var(--pt-surface)] text-sm focus:outline-none focus:ring-2 focus:ring-[var(--pt-green)]"

function fromSuggestion(s: RestockSuggestion): Line {
  const parts = [
    `${s.stock_on_hand} ${s.base_unit}s on hand`,
    s.avg_daily > 0 ? `sells ${s.avg_daily}/day` : "no recent sales",
    s.on_order > 0 ? `${s.on_order} on order` : null,
  ].filter(Boolean)
  return {
    product_id: s.product_id, name: s.name, strength: s.strength, base_unit: s.base_unit,
    pack_label: s.pack_label, units_per_pack: s.units_per_pack, packs: s.suggested_packs,
    cost: s.cost_per_pack, supplier_id: s.supplier_id, included: true, hint: parts.join(" · "), reason: s.reason,
  }
}

export default function RestockPlannerPage() {
  const router = useRouter()
  const qc = useQueryClient()
  const { branchId, branches, ready } = useBranchScope()
  const setActiveBranch = useUIStore((s) => s.setActiveBranch)
  const canSeeCost = useCan("cost.view")

  const [windowDays, setWindowDays] = useState(30)
  const [coverDays, setCoverDays] = useState(30)
  const [costBasis, setCostBasis] = useState<"last" | "avg">("last")
  // Lines the user has edited/added, keyed by product. Suggestions fill in the rest.
  const [edits, setEdits] = useState<Record<string, Line>>({})
  const [removed, setRemoved] = useState<Set<string>>(new Set())
  // What's ticked: the "Start with" choice decides, until the user ticks or
  // unticks a line themselves (`ticks` holds those choices).
  const [startWith, setStartWith] = useStartWith()
  const [ticks, setTicks] = useState<Record<string, boolean>>({})
  const [selectedOnly, setSelectedOnly] = useState(false)
  // "I'll pick": the list shows only picks; unticked suggestions fold away below.
  const [showRest, setShowRest] = useState(false)
  const [flash, setFlash] = useState<string | null>(null)
  const [expected, setExpected] = useState("")
  const [creating, setCreating] = useState<string | null>(null)

  const { data, isLoading, isFetching } = useQuery<{ suggestions: RestockSuggestion[] }>({
    queryKey: ["restock-suggestions", branchId, windowDays, coverDays, costBasis],
    enabled: !!branchId,
    queryFn: async () => {
      const qs = new URLSearchParams({ branch_id: branchId!, window: String(windowDays), cover: String(coverDays), cost: costBasis })
      const res = await fetch(`/api/purchase-orders/suggestions?${qs}`)
      if (!res.ok) throw new Error("Failed to load suggestions")
      return res.json() as Promise<{ suggestions: RestockSuggestion[] }>
    },
  })

  const { data: supplierData } = useSuppliers()
  const suppliers = useMemo(() => supplierData ?? [], [supplierData])
  const supplierName = (id: string | null) => (id ? suppliers.find((s) => s.id === id)?.name ?? "Supplier" : "No supplier yet")

  const lines: Line[] = useMemo(() => {
    const base = (data?.suggestions ?? []).map(fromSuggestion)
    const map = new Map(base.map((l) => [l.product_id, l]))
    for (const [id, l] of Object.entries(edits)) map.set(id, l)
    return [...map.values()]
      .filter((l) => !removed.has(l.product_id))
      .map((l) => ({ ...l, included: ticks[l.product_id] ?? tickedByDefault(l.reason, startWith) }))
  }, [data, edits, removed, ticks, startWith])
  const selectedCount = lines.filter((l) => l.included).length
  const pickMode = startWith === "pick"
  const hideUnticked = selectedOnly || pickMode
  const unpicked = useMemo(() => {
    const order = { out_of_stock: 0, low_stock: 1, demand: 2, manual: 3 } as const
    return lines.filter((l) => !l.included).sort((a, b) => order[a.reason] - order[b.reason] || a.name.localeCompare(b.name))
  }, [lines])
  const reasonCounts = useMemo(() => {
    const c = new Map<Line["reason"], string[]>()
    for (const l of lines) c.set(l.reason, [...(c.get(l.reason) ?? []), l.product_id])
    return (["out_of_stock", "low_stock", "demand", "manual"] as const).filter((r) => c.has(r)).map((r) => ({ reason: r, ids: c.get(r)! }))
  }, [lines])

  const groups = useMemo(() => {
    const nameOf = (id: string) => suppliers.find((s) => s.id === id)?.name ?? "Supplier"
    const g = new Map<string, Line[]>()
    for (const l of lines) {
      if (hideUnticked && !l.included) continue
      const key = l.supplier_id ?? NO_SUPPLIER
      g.set(key, [...(g.get(key) ?? []), l])
    }
    // Named suppliers first, "no supplier" last.
    return [...g.entries()].sort(([a], [b]) => (a === NO_SUPPLIER ? 1 : b === NO_SUPPLIER ? -1 : nameOf(a).localeCompare(nameOf(b))))
  }, [lines, suppliers, hideUnticked])

  const lineTotal = (l: Line) => (l.cost == null ? 0 : l.cost * l.packs)
  const groupTotal = (ls: Line[]) => ls.filter((l) => l.included).reduce((s, l) => s + lineTotal(l), 0)
  const grandTotal = groups.reduce((s, [, ls]) => s + groupTotal(ls), 0)
  const includedGroups = groups.filter(([, ls]) => ls.some((l) => l.included))

  function tick(ids: string[], on: boolean) {
    setTicks((t) => ({ ...t, ...Object.fromEntries(ids.map((id) => [id, on])) }))
  }

  function chooseStart(v: StartWith) {
    setStartWith(v)
    setTicks({}) // re-apply the choice; typed quantities and costs stay
    setSelectedOnly(false)
    setShowRest(false)
  }

  /** Bring a line into view and highlight it briefly (after the list re-renders). */
  function reveal(id: string) {
    setFlash(id)
    setTimeout(() => document.getElementById(`po-row-${id}`)?.scrollIntoView({ block: "center", behavior: "smooth" }), 60)
    setTimeout(() => setFlash((f) => (f === id ? null : f)), 1800)
  }

  function update(id: string, patch: Partial<Line>) {
    const current = lines.find((l) => l.product_id === id)
    if (!current) return
    setEdits((e) => ({ ...e, [id]: { ...current, ...patch } }))
  }

  function addProduct(p: ProductWithStock) {
    const id = p.product_id || (p as { id?: string }).id
    if (!id) return
    const existing = lines.find((l) => l.product_id === id)
    if (existing) {
      // Already suggested (or added): pick it rather than refuse it.
      if (!existing.included) {
        tick([id], true)
        toast.success(`${existing.name} picked · ${existing.packs} pack${existing.packs === 1 ? "" : "s"} suggested`)
      }
      reveal(id)
      return
    }
    const upp = p.units_per_pack ?? 1
    setRemoved((r) => { const n = new Set(r); n.delete(id); return n })
    setTicks((t) => { const n = { ...t }; delete n[id]; return n })
    setEdits((e) => ({
      ...e,
      [id]: {
        product_id: id, name: p.name ?? "Item", strength: p.strength ?? null, base_unit: p.base_unit ?? "unit",
        pack_label: p.pack_label ?? null, units_per_pack: upp, packs: 1,
        cost: p.cost_price != null ? Math.round(p.cost_price * upp * 100) / 100 : null,
        supplier_id: null, included: true, hint: `${p.stock_on_hand ?? 0} ${p.base_unit ?? "unit"}s on hand`, reason: "manual",
      },
    }))
    reveal(id)
  }

  // One key per supplier group's order: a retried submission can't create the
  // same draft twice.
  const idem = useIdempotencyKey()

  async function createOrders(keys: string[]) {
    const todo = includedGroups.filter(([k]) => keys.includes(k))
    if (todo.length === 0) return
    setCreating(keys.length === 1 ? keys[0]! : "all")
    const created: string[] = []
    try {
      for (const [key, ls] of todo) {
        const items = ls.filter((l) => l.included && l.packs > 0).map((l) => ({
          product_id: l.product_id, quantity_ordered: l.packs, units_per_pack: l.units_per_pack,
          pack_label: l.pack_label, ...(canSeeCost ? { unit_cost: l.cost } : {}),
        }))
        if (items.length === 0) continue
        const body = {
          branch_id: branchId, supplier_id: key === NO_SUPPLIER ? null : key,
          expected_date: expected || null, items,
        }
        const res = await fetch("/api/purchase-orders", {
          method: "POST",
          headers: { "Content-Type": "application/json", ...idem.headerFor(body) },
          body: JSON.stringify(body),
        })
        const json = (await res.json()) as { id?: string; error?: string }
        if (!res.ok || !json.id) throw new Error(json.error ?? "Failed to create order")
        created.push(json.id)
        setRemoved((r) => new Set([...r, ...ls.map((l) => l.product_id)]))
      }
      idem.reset()
      void qc.invalidateQueries({ queryKey: ["purchase-orders"] })
      void qc.invalidateQueries({ queryKey: ["restock-suggestions"] })
      if (created.length === 1) {
        toast.success("Draft order created — review it, then send it to the supplier")
        router.push(`/purchase-orders/${created[0]}`)
      } else if (created.length > 1) {
        toast.success(`${created.length} draft orders created, one per supplier`)
        router.push("/purchase-orders")
      }
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "Failed to create order")
    } finally {
      setCreating(null)
    }
  }

  if (!ready) return null
  if (!branchId) {
    return (
      <div className="max-w-md mx-auto mt-10 bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] p-6">
        <h1 className="text-lg font-bold">Which branch are you restocking?</h1>
        <p className="text-sm text-[var(--pt-text-secondary)] mt-1 mb-4">Suggestions use that branch&apos;s stock and sales.</p>
        <div className="space-y-2">
          {branches.map((b) => (
            <button key={b.id} onClick={() => setActiveBranch(b.id)}
              className="w-full text-left px-4 py-3 rounded-lg border border-[var(--pt-border)] hover:border-[var(--pt-green)] hover:bg-[var(--pt-green-50)] text-sm font-semibold transition-colors">
              {b.name}
            </button>
          ))}
        </div>
      </div>
    )
  }

  return (
    <div className="pb-24">
      <div className="flex items-start gap-3 mb-5">
        <button onClick={() => router.push("/purchase-orders")} aria-label="Back"
          className="w-8 h-8 mt-0.5 rounded-md flex items-center justify-center text-[var(--pt-text-secondary)] hover:bg-[var(--pt-muted-strong)] transition-colors">
          <ArrowLeft size={16} />
        </button>
        <div>
          <h1 className="text-2xl font-bold tracking-tight flex items-center gap-2"><Sparkles size={20} className="text-[var(--pt-green)]" /> Restock planner</h1>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-0.5">
            Items that are out, low or won&apos;t last, sized from recent sales and grouped by supplier. Choose what to start with, tick what you want, then create draft orders.
          </p>
        </div>
      </div>

      {/* Planning knobs */}
      <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] p-4 mb-4 grid grid-cols-2 md:grid-cols-4 gap-3">
        <label className="text-xs font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
          Based on sales from the last
          <select value={windowDays} onChange={(e) => setWindowDays(Number(e.target.value))} className={`${selectCls} w-full mt-1 normal-case tracking-normal font-normal`}>
            {[7, 14, 30, 60, 90].map((d) => <option key={d} value={d}>{d} days</option>)}
          </select>
        </label>
        <label className="text-xs font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
          Order enough for
          <select value={coverDays} onChange={(e) => setCoverDays(Number(e.target.value))} className={`${selectCls} w-full mt-1 normal-case tracking-normal font-normal`}>
            {[7, 14, 21, 30, 45, 60, 90].map((d) => <option key={d} value={d}>{d} days</option>)}
          </select>
        </label>
        {canSeeCost && (
          <label className="text-xs font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
            Budget using
            <select value={costBasis} onChange={(e) => setCostBasis(e.target.value as "last" | "avg")} className={`${selectCls} w-full mt-1 normal-case tracking-normal font-normal`}>
              <option value="last">Last purchase cost</option>
              <option value="avg">Average cost (6 months)</option>
            </select>
          </label>
        )}
        <label className="text-xs font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
          Delivery needed by
          <Input type="date" value={expected} onChange={(e) => setExpected(e.target.value)} className="h-9 mt-1 normal-case tracking-normal font-normal" />
        </label>
      </div>

      {/* What to start with, and quick ticking */}
      <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] p-3 sm:p-4 mb-4 space-y-3">
        <div className="flex flex-col sm:flex-row sm:items-center gap-2 sm:gap-3">
          <span className="text-xs font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide shrink-0">Start with</span>
          <div role="radiogroup" aria-label="Start with" className="grid grid-cols-3 sm:inline-grid rounded-lg border border-[var(--pt-border)] bg-[var(--pt-muted)] p-0.5 gap-0.5">
            {START_OPTIONS.map((o) => (
              <button key={o.key} type="button" role="radio" aria-checked={startWith === o.key} onClick={() => chooseStart(o.key)}
                className={`min-h-8 px-2.5 py-1 rounded-md text-[13px] font-medium leading-tight transition-colors ${startWith === o.key
                  ? "bg-[var(--pt-surface)] text-[var(--pt-text)] shadow-sm"
                  : "text-[var(--pt-text-secondary)] hover:text-[var(--pt-text)]"}`}>
                {o.label}
              </button>
            ))}
          </div>
          <span className="text-xs text-[var(--pt-text-secondary)]">{START_OPTIONS.find((o) => o.key === startWith)!.hint}</span>
        </div>
        {lines.length > 0 && (
          <div className="flex flex-wrap items-center gap-2 text-xs">
            {reasonCounts.map(({ reason, ids }) => (
              <button key={reason} type="button" onClick={() => tick(ids, true)} title={`Tick all “${REASON[reason].label}” items`}
                className={`px-2 h-6 rounded font-bold hover:ring-1 hover:ring-current ${REASON[reason].cls}`}>
                {REASON[reason].label} {ids.length}
              </button>
            ))}
            <span className="flex-1" />
            <button type="button" onClick={() => tick(lines.map((l) => l.product_id), true)} className="h-7 px-2 rounded-md font-semibold text-[var(--pt-green-700)] hover:bg-[var(--pt-muted)]">Select all</button>
            <button type="button" onClick={() => tick(lines.map((l) => l.product_id), false)} className="h-7 px-2 rounded-md font-semibold text-[var(--pt-text-secondary)] hover:bg-[var(--pt-muted)]">Clear all</button>
            {!pickMode && <label className="flex items-center gap-1.5 h-7 px-2 rounded-md text-[var(--pt-text-secondary)] cursor-pointer hover:bg-[var(--pt-muted)]">
              <input type="checkbox" checked={selectedOnly} onChange={(e) => setSelectedOnly(e.target.checked)} className="accent-[var(--pt-green)]" />
              Selected only
            </label>}
          </div>
        )}
      </div>

      <AddProductBar branchId={branchId} onAdd={addProduct} lines={lines}
        placeholder={pickMode ? "Search a drug to add it to this order…" : "Add another product to order…"} />

      {isLoading ? (
        <div className="space-y-3">
          {Array.from({ length: 3 }).map((_, i) => <div key={i} className="h-40 rounded-xl bg-[var(--pt-muted-strong)] animate-pulse" />)}
        </div>
      ) : groups.length === 0 && lines.length > 0 && pickMode ? (
        <div className="bg-[var(--pt-surface)] rounded-xl border border-dashed border-[var(--pt-border)] py-10 px-6 text-center">
          <p className="font-semibold">Your order is empty</p>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-1">Search for a drug above to add it, or pick from the {unpicked.length} suggestions below.</p>
        </div>
      ) : groups.length === 0 && lines.length > 0 ? (
        <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] py-14 px-6 text-center">
          <p className="font-semibold">Nothing ticked yet</p>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-1">
            <button type="button" onClick={() => setSelectedOnly(false)} className="font-semibold text-[var(--pt-green-700)] hover:underline">Show all {lines.length} items</button> and tick the ones to order.
          </p>
        </div>
      ) : groups.length === 0 ? (
        <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] py-14 px-6 text-center">
          <p className="font-semibold">Nothing needs restocking for {coverDays} days</p>
          <p className="text-sm text-[var(--pt-text-secondary)] mt-1">Try a longer cover period, or add products manually above.</p>
        </div>
      ) : (
        <div className={`space-y-4 ${isFetching ? "opacity-70 transition-opacity" : ""}`}>
          {groups.map(([key, ls]) => (
            <section key={key} className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] overflow-hidden">
              <header className="flex flex-wrap items-center justify-between gap-2 px-4 sm:px-5 py-3 bg-[var(--pt-muted)] border-b border-[var(--pt-border)]">
                <div className="flex items-center gap-2 min-w-0">
                  <input type="checkbox" checked={ls.every((l) => l.included)}
                    ref={(el) => { if (el) el.indeterminate = ls.some((l) => l.included) && !ls.every((l) => l.included) }}
                    onChange={(e) => tick(ls.map((l) => l.product_id), e.target.checked)}
                    className="w-4 h-4 accent-[var(--pt-green)] shrink-0" aria-label={`Tick all items from ${supplierName(key === NO_SUPPLIER ? null : key)}`} />
                  <Truck size={16} className="text-[var(--pt-text-secondary)] shrink-0" />
                  <span className="font-semibold truncate">{supplierName(key === NO_SUPPLIER ? null : key)}</span>
                  <span className="text-xs text-[var(--pt-text-secondary)]">{ls.filter((l) => l.included).length} of {ls.length} ticked</span>
                </div>
                <div className="flex items-center gap-3">
                  {canSeeCost && <span className="text-sm font-semibold tabular-nums">{formatKES(groupTotal(ls))}</span>}
                  <Button size="sm" variant="outline" disabled={!!creating || !ls.some((l) => l.included)} onClick={() => createOrders([key])}>
                    {creating === key ? <Loader2 size={14} className="animate-spin" /> : "Create draft"}
                  </Button>
                </div>
              </header>
              {key === NO_SUPPLIER && (
                <p className="px-4 sm:px-5 py-2 text-xs text-[var(--pt-text-secondary)] flex items-center gap-1.5 border-b border-[var(--pt-border)]">
                  <Info size={13} /> Pick a supplier for these items below, or create the order without one and set it later.
                </p>
              )}
              <div className="divide-y divide-[var(--pt-border)]">
                {ls.map((l) => (
                  <div key={l.product_id} id={`po-row-${l.product_id}`}
                    className={`px-4 sm:px-5 transition-colors duration-700 ${l.included ? "py-3" : "py-2.5"} ${flash === l.product_id ? "bg-[var(--pt-green-50)]" : ""}`}>
                    <div className="flex items-start gap-3">
                      <input id={`po-line-${l.product_id}`} type="checkbox" checked={l.included} onChange={(e) => tick([l.product_id], e.target.checked)}
                        className="mt-0.5 w-4 h-4 accent-[var(--pt-green)] shrink-0" />
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-2 flex-wrap">
                          <label htmlFor={`po-line-${l.product_id}`} className={`text-sm font-semibold cursor-pointer ${l.included ? "" : "text-[var(--pt-text-secondary)]"}`}>{l.name}{l.strength ? ` ${l.strength}` : ""}</label>
                          <span className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${REASON[l.reason].cls}`}>{REASON[l.reason].label}</span>
                        </div>
                        {l.hint && <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5">{l.hint}</p>}
                        {/* Quantity, cost and supplier only for ticked lines, so a long list stays scannable. */}
                        {l.included && <div className="mt-2 flex flex-wrap items-center gap-2">
                          <div className="flex items-center gap-1">
                            <button onClick={() => update(l.product_id, { packs: Math.max(1, l.packs - 1) })} aria-label="Fewer"
                              className="w-8 h-8 rounded-md border border-[var(--pt-border)] flex items-center justify-center hover:bg-[var(--pt-muted)]"><Minus size={13} /></button>
                            <input value={l.packs} inputMode="numeric" aria-label="Packs to order"
                              onChange={(e) => update(l.product_id, { packs: Math.max(1, parseInt(e.target.value.replace(/\D/g, "") || "1", 10)) })}
                              className="w-14 h-8 rounded-md border border-[var(--pt-border)] bg-[var(--pt-surface)] text-center text-sm font-semibold tabular-nums" />
                            <button onClick={() => update(l.product_id, { packs: l.packs + 1 })} aria-label="More"
                              className="w-8 h-8 rounded-md border border-[var(--pt-border)] flex items-center justify-center hover:bg-[var(--pt-muted)]"><Plus size={13} /></button>
                          </div>
                          <span className="text-xs text-[var(--pt-text-secondary)]">
                            × {l.pack_label ?? (l.units_per_pack > 1 ? `pack of ${l.units_per_pack}` : l.base_unit)}
                            {l.units_per_pack > 1 ? ` = ${(l.packs * l.units_per_pack).toLocaleString()} ${l.base_unit}s` : ""}
                          </span>
                          {canSeeCost && (
                            <label className="flex items-center gap-1 text-xs text-[var(--pt-text-secondary)]">
                              @ KES
                              <input type="number" min={0} step="0.01" value={l.cost ?? ""} placeholder="cost"
                                onChange={(e) => update(l.product_id, { cost: e.target.value === "" ? null : Number(e.target.value) })}
                                className="w-24 h-8 rounded-md border border-[var(--pt-border)] bg-[var(--pt-surface)] px-2 text-sm tabular-nums" />
                              /pack
                            </label>
                          )}
                          <select value={l.supplier_id ?? NO_SUPPLIER} onChange={(e) => update(l.product_id, { supplier_id: e.target.value === NO_SUPPLIER ? null : e.target.value })}
                            className={`${selectCls} h-8 text-xs max-w-44`} aria-label="Supplier">
                            <option value={NO_SUPPLIER}>No supplier</option>
                            {suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                          </select>
                        </div>}
                      </div>
                      <div className="flex flex-col items-end gap-1 shrink-0">
                        {canSeeCost && l.included && <span className="text-sm font-semibold tabular-nums">{l.cost == null ? "—" : formatKES(lineTotal(l))}</span>}
                        {/* Suggestions are unticked, not removed; only products added by hand can be taken off. */}
                        {l.reason === "manual" && (
                          <button onClick={() => setRemoved((r) => new Set([...r, l.product_id]))} aria-label={`Remove ${l.name}`}
                            className="w-7 h-7 rounded-md flex items-center justify-center text-[var(--pt-text-tertiary)] hover:bg-red-50 dark:hover:bg-red-500/15 hover:text-[var(--pt-red)]">
                            <Trash2 size={13} />
                          </button>
                        )}
                      </div>
                    </div>
                  </div>
                ))}
              </div>
            </section>
          ))}
        </div>
      )}

      {/* "I'll pick": the suggestions not picked, folded away until wanted. */}
      {pickMode && !isLoading && unpicked.length > 0 && (
        <section className="mt-4 bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] overflow-hidden">
          <button type="button" onClick={() => setShowRest((v) => !v)} aria-expanded={showRest}
            className="w-full flex items-center justify-between gap-2 px-4 sm:px-5 py-3 text-left hover:bg-[var(--pt-muted)]">
            <span className="text-sm font-semibold">
              Suggestions you haven&apos;t picked <span className="text-[var(--pt-text-secondary)] font-normal">· {unpicked.length}</span>
            </span>
            <span className="flex items-center gap-1 text-xs font-semibold text-[var(--pt-green-700)]">
              {showRest ? "Hide" : "Show"} <ChevronDown size={14} className={`transition-transform ${showRest ? "rotate-180" : ""}`} />
            </span>
          </button>
          {showRest && (
            <div className="divide-y divide-[var(--pt-border)] border-t border-[var(--pt-border)]">
              {unpicked.map((l) => (
                <label key={l.product_id} className="flex items-start gap-3 px-4 sm:px-5 py-2.5 cursor-pointer hover:bg-[var(--pt-muted)]">
                  <input type="checkbox" checked={false} onChange={() => { tick([l.product_id], true); reveal(l.product_id) }}
                    className="mt-0.5 w-4 h-4 accent-[var(--pt-green)] shrink-0" />
                  <span className="min-w-0 flex-1">
                    <span className="flex items-center gap-2 flex-wrap">
                      <span className="text-sm font-semibold">{l.name}{l.strength ? ` ${l.strength}` : ""}</span>
                      <span className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${REASON[l.reason].cls}`}>{REASON[l.reason].label}</span>
                    </span>
                    {l.hint && <span className="block text-xs text-[var(--pt-text-secondary)] mt-0.5">{l.hint}</span>}
                  </span>
                  <span className="text-xs text-[var(--pt-text-secondary)] shrink-0 mt-0.5">{l.packs} pack{l.packs === 1 ? "" : "s"}</span>
                </label>
              ))}
            </div>
          )}
        </section>
      )}

      {/* Sticky budget bar */}
      {lines.length > 0 && (
        <div className="fixed bottom-0 left-0 right-0 lg:left-60 z-30 border-t border-[var(--pt-border)] bg-[var(--pt-surface)]/95 backdrop-blur px-4 sm:px-7 pt-3"
          style={{ paddingBottom: "calc(0.75rem + env(safe-area-inset-bottom, 0px))" }}>
          <div className="flex items-center justify-between gap-3 max-w-6xl">
            <div>
              <p className="text-xs text-[var(--pt-text-secondary)]">
                {selectedCount} of {lines.length} selected
                {includedGroups.length > 0 ? ` · ${includedGroups.length} supplier${includedGroups.length === 1 ? "" : "s"}` : ""}
              </p>
              {canSeeCost && <p className="text-lg font-bold tabular-nums">Budget {formatKES(grandTotal)}</p>}
            </div>
            <Button onClick={() => createOrders(includedGroups.map(([k]) => k))} disabled={!!creating || selectedCount === 0} className="gap-2">
              {creating === "all" ? <Loader2 size={15} className="animate-spin" /> : <Plus size={15} />}
              {selectedCount === 0 ? "Pick items to order"
                : includedGroups.length === 1 ? "Create draft order" : `Create ${includedGroups.length} draft orders`}
            </Button>
          </div>
        </div>
      )}
    </div>
  )
}

/** Search the catalogue and add anything the planner didn't suggest. */
function AddProductBar({ branchId, onAdd, lines, placeholder }: {
  branchId: string; onAdd: (p: ProductWithStock) => void; lines: Line[]; placeholder: string
}) {
  const [q, setQ] = useState("")
  const debounced = useDebounce(q, 250)
  const { data, isFetching } = useQuery<{ products: ProductWithStock[] }>({
    queryKey: ["po-add-search", branchId, debounced],
    enabled: debounced.trim().length >= 2,
    queryFn: async () => {
      const qs = new URLSearchParams({ q: debounced.trim(), branch_id: branchId, context: "receive" })
      const res = await fetch(`/api/products/search?${qs}`)
      return res.ok ? (res.json() as Promise<{ products: ProductWithStock[] }>) : { products: [] }
    },
  })
  const results = debounced.trim().length >= 2 ? (data?.products ?? []).slice(0, 8) : []
  const onList = new Map(lines.map((l) => [l.product_id, l]))
  const choose = (p: ProductWithStock) => { onAdd(p); setQ("") }
  return (
    <div className="relative mb-4">
      <Search size={15} className="absolute left-3 top-1/2 -translate-y-1/2 text-[var(--pt-text-tertiary)]" />
      <Input value={q} onChange={(e) => setQ(e.target.value)} placeholder={placeholder} className="pl-9 h-10"
        onKeyDown={(e) => {
          if (e.key === "Enter" && results[0]) { e.preventDefault(); choose(results[0]) }
          if (e.key === "Escape") setQ("")
        }} />
      {isFetching && <Loader2 size={14} className="absolute right-3 top-1/2 -translate-y-1/2 animate-spin text-[var(--pt-text-tertiary)]" />}
      {results.length > 0 && (
        <div className="absolute z-20 mt-1 w-full bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] shadow-lg overflow-hidden">
          {results.map((p, i) => {
            const l = onList.get(p.product_id || (p as { id?: string }).id || "")
            return (
              <button key={p.product_id} onClick={() => choose(p)}
                className={`w-full text-left px-4 py-2.5 hover:bg-[var(--pt-muted)] flex items-center justify-between gap-3 text-sm ${i === 0 ? "bg-[var(--pt-muted)]/60" : ""}`}>
                <span className="truncate">{p.name}{p.strength ? ` ${p.strength}` : ""}</span>
                <span className="flex items-center gap-2 shrink-0 text-xs text-[var(--pt-text-secondary)]">
                  {l?.included ? (
                    <span className="flex items-center gap-1 font-semibold text-[var(--pt-green-700)]"><Check size={13} /> Picked</span>
                  ) : l && l.reason !== "manual" ? (
                    <>
                      <span className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${REASON[l.reason].cls}`}>{REASON[l.reason].label}</span>
                      <span>suggest {l.packs} pack{l.packs === 1 ? "" : "s"}</span>
                    </>
                  ) : (
                    <span>{p.stock_on_hand ?? 0} on hand</span>
                  )}
                </span>
              </button>
            )
          })}
        </div>
      )}
    </div>
  )
}
