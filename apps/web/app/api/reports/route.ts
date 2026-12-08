import { NextRequest, NextResponse } from "next/server"
import { and, desc, eq, gte, inArray, lt, asc, sql } from "drizzle-orm"
import { alias } from "drizzle-orm/pg-core"
import { withTenant, sale, sale_item, product, product_batch, product_stock, user, branch, org_addon, staff_profile, role_permission } from "@pharmatrack/db"
import { addChannels, emptyChannels, resolvePermissions, type ChannelCents } from "@pharmatrack/core"
import { stationReport } from "@/lib/cashier-station/report"
import { loadSaleChannels } from "@/lib/payments/channels"
import { getTenantContext, requireActiveSubscription } from "@/lib/auth/helpers"
import { requireFeatureApi } from "@/lib/entitlements"
import { forbidden } from "@/lib/api-auth"
import { isLowStock, recentlySoldProductIds } from "@/lib/stock/lowStock"

const TZ_OFFSET_MS = 3 * 60 * 60 * 1000
function toNairobiDate(d: Date): string {
  return new Date(d.getTime() + TZ_OFFSET_MS).toISOString().slice(0, 10)
}

/** Per-transaction amounts by channel, so the CSV export says where each sale's money went. */
function paidColumns(ch: ChannelCents | undefined) {
  const c = ch ?? emptyChannels()
  return { paid_cash: c.cash / 100, paid_mpesa: c.mpesa / 100, paid_card: c.card / 100, on_credit: c.credit / 100 }
}

// Who served at the order desk (ADR-021): a second join on user.
const seller = alias(user, "seller")

export async function GET(request: NextRequest) {
  const { searchParams } = new URL(request.url)
  const report = searchParams.get("report") ?? "sales"
  const from = searchParams.get("from")
  const to = searchParams.get("to")
  const branchId = searchParams.get("branch_id")

  const ctx = await getTenantContext()
  if (!ctx) return NextResponse.json({ error: "Unauthorized" }, { status: 401 })
  const subErr = await requireActiveSubscription(ctx.organizationId)
  if (subErr) return subErr
  if (!ctx.permissions.includes("reports.view")) return forbidden("reports.view")
  const locked = await requireFeatureApi(ctx.organizationId, "reports")
  if (locked) return locked

  // Nairobi date strings → UTC instants. RLS already scopes to the org, so when no
  // branch is given we simply omit the branch filter (all org branches).
  const fromUtc = from ? new Date(new Date(from).getTime() - TZ_OFFSET_MS) : null
  const toUtcExclusive = to ? new Date(new Date(to).getTime() - TZ_OFFSET_MS + 86_400_000) : null

  return withTenant(ctx, async (db) => {
    if (report === "sales") {
      const sales = await db.select({
        id: sale.id, created_at: sale.created_at, receipt_number: sale.receipt_number,
        payment_method: sale.payment_method, total_amount: sale.total_amount, discount_amount: sale.discount_amount,
        cashier_name: user.name, branch_name: branch.name,
        cashier_id: sale.cashier_id, branch_id: sale.branch_id, sold_by_name: seller.name,
        counter_order_id: sale.counter_order_id, offline_reference: sale.offline_reference,
      }).from(sale)
        .leftJoin(user, eq(user.id, sale.cashier_id))
        .leftJoin(seller, eq(seller.id, sale.sold_by))
        .leftJoin(branch, eq(branch.id, sale.branch_id))
        .where(and(
          eq(sale.status, "completed"),
          branchId ? eq(sale.branch_id, branchId) : undefined,
          fromUtc ? gte(sale.created_at, fromUtc) : undefined,
          toUtcExclusive ? lt(sale.created_at, toUtcExclusive) : undefined,
        )).orderBy(desc(sale.created_at))

      const saleIds = sales.map((s) => s.id)
      const items = saleIds.length
        ? await db.select({
            sale_id: sale_item.sale_id, product_name: sale_item.product_name, quantity: sale_item.quantity,
            line_total: sale_item.line_total, product_cost: product.cost_price, batch_cost: sql<string | null>`coalesce(${sale_item.unit_cost}, ${product_batch.cost_price})`,
          }).from(sale_item)
            .leftJoin(product, eq(product.id, sale_item.product_id))
            .leftJoin(product_batch, eq(product_batch.id, sale_item.batch_id))
            .where(inArray(sale_item.sale_id, saleIds))
        : []

      const itemsBySale: Record<string, typeof items> = {}
      for (const it of items) {
        if (!it.sale_id) continue
        ;(itemsBySale[it.sale_id] ??= []).push(it)
      }

      // Where the money came in, from the payment rows (exact split amounts,
      // card included) — see packages/core/src/paymentChannels.ts.
      const channelsBySale = await loadSaleChannels(db, sales)
      const kes = (c: number) => c / 100

      // revenue in KES (as before); channel amounts in cents until output.
      type Day = { revenue: number; count: number } & ChannelCents
      const byDay: Record<string, Day> = {}
      const byCashier: Record<string, { name: string; revenue: number; count: number }> = {}
      let totalRevenue = 0, totalDiscount = 0, transactionCount = 0
      let paid = emptyChannels()

      for (const s of sales) {
        const amt = Number(s.total_amount), disc = Number(s.discount_amount)
        const ch = channelsBySale.get(s.id) ?? emptyChannels()
        const day = toNairobiDate(s.created_at)
        const d = (byDay[day] ??= { revenue: 0, count: 0, ...emptyChannels() })
        d.revenue += amt; d.count++
        Object.assign(d, addChannels(d, ch))

        const cashierName = s.cashier_name ?? "Unknown"
        if (!byCashier[cashierName]) byCashier[cashierName] = { name: cashierName, revenue: 0, count: 0 }
        byCashier[cashierName].revenue += amt; byCashier[cashierName].count++

        totalRevenue += amt; totalDiscount += disc; transactionCount++
        paid = addChannels(paid, ch)
      }

      // Top products with cost & profit. Cost basis: the cost snapshotted on the
      // sale line (migration 026), else the batch sold, else the product's current cost. Profit = revenue (post-discount) − cost.
      const unitCost = (it: { batch_cost: string | null; product_cost: string | null }): number | null => {
        if (it.batch_cost != null) return Number(it.batch_cost)
        return it.product_cost != null ? Number(it.product_cost) : null
      }
      const itemTotals: Record<string, { name: string; qty: number; revenue: number; cost: number; profit: number; costKnown: boolean }> = {}
      let totalCost = 0, totalProfit = 0
      for (const it of items) {
        const lt2 = Number(it.line_total)
        const e = (itemTotals[it.product_name] ??= { name: it.product_name, qty: 0, revenue: 0, cost: 0, profit: 0, costKnown: true })
        e.qty += it.quantity; e.revenue += lt2
        const uc = unitCost(it)
        if (uc == null) e.costKnown = false
        else { const lineCost = uc * it.quantity; e.cost += lineCost; e.profit += lt2 - lineCost; totalCost += lineCost; totalProfit += lt2 - lineCost }
      }
      const topProducts = Object.values(itemTotals).sort((a, b) => b.revenue - a.revenue).slice(0, 10)
        .map((p) => ({ name: p.name, qty: p.qty, revenue: p.revenue, cost: p.cost, profit: p.profit, margin: p.costKnown && p.revenue > 0 ? p.profit / p.revenue : null }))

      const dailyChart = Object.entries(byDay).sort(([a], [b]) => a.localeCompare(b)).map(([date, v]) => ({
        date, revenue: v.revenue, count: v.count,
        cash: kes(v.cash), mpesa: kes(v.mpesa), card: kes(v.card), credit: kes(v.credit), unallocated: kes(v.unallocated),
      }))

      // Cashier station (ADR-021): only for pharmacies that have (or had) the
      // add-on — everyone else gets exactly the report they always did.
      const [hasAddon] = await db.select({ code: org_addon.addon_code }).from(org_addon).limit(1)
      let station: ReturnType<typeof stationReport> | null = null
      if (hasAddon) {
        const stationBranches = new Map((await db.select({ id: branch.id, direct: branch.order_desk_direct_sale })
          .from(branch).where(eq(branch.cashier_station_enabled, true))).map((b) => [b.id, { direct: b.direct }]))
        const sellerIds = [...new Set(sales.map((s) => s.cashier_id).filter((id): id is string => !!id))]
        const roles = sellerIds.length
          ? await db.select({ id: staff_profile.user_id, role: staff_profile.role }).from(staff_profile).where(inArray(staff_profile.user_id, sellerIds))
          : []
        const overrides = await db.select({ role: role_permission.role, capability: role_permission.capability, allowed: role_permission.allowed }).from(role_permission)
        const collects = new Set(roles.filter((r) => resolvePermissions(r.role, overrides).includes("orders.collect")).map((r) => r.id))
        station = stationReport(
          sales.map((s) => ({ ...s, total_amount: Number(s.total_amount) })),
          { stationBranches, canCollect: (id) => !!id && collects.has(id) },
        )
      }

      return NextResponse.json({
        station,
        summary: {
          totalRevenue, totalDiscount, transactionCount, totalCost, totalProfit,
          totalCash: kes(paid.cash), totalMpesa: kes(paid.mpesa), totalCard: kes(paid.card), totalCredit: kes(paid.credit), totalUnallocated: kes(paid.unallocated),
          // Kept for older Android builds that still read it; split money is
          // now inside totalCash / totalMpesa at its real amounts.
          totalSplit: 0,
        },
        dailyChart,
        byCashier: Object.values(byCashier).sort((a, b) => b.revenue - a.revenue),
        topProducts,
        transactions: sales.slice(0, 100).map((s) => ({
          id: s.id, receipt_number: s.receipt_number, created_at: s.created_at, payment_method: s.payment_method,
          total_amount: Number(s.total_amount), discount_amount: Number(s.discount_amount),
          cashier: s.cashier_name ?? "—", branch: s.branch_name ?? "—", item_count: (itemsBySale[s.id] ?? []).length,
          ...paidColumns(channelsBySale.get(s.id)),
          ...(station && { sold_by: s.sold_by_name ?? "" }),
        })),
      })
    }

    if (report === "inventory") {
      const stock = await db.select().from(product_stock)
        .where(and(eq(product_stock.is_active, true), branchId ? eq(product_stock.branch_id, branchId) : undefined))
        .orderBy(asc(product_stock.name))

      const now = Date.now()
      const num = (v: string | number | null) => (v == null ? null : Number(v))
      const sold = await recentlySoldProductIds(db, branchId)
      const rows = stock.map((p) => {
        const days = p.earliest_expiry ? Math.ceil((new Date(p.earliest_expiry).getTime() - now) / 86_400_000) : null
        return {
          ...p, selling_price: num(p.selling_price), cost_price: num(p.cost_price), max_discount_percent: num(p.max_discount_percent),
          expiry_days: days,
          status: (p.stock_on_hand ?? 0) === 0 ? "out_of_stock"
            : isLowStock(p.stock_on_hand, p.reorder_level, !!p.product_id && sold.has(p.product_id)) ? "low_stock"
            : days !== null && days <= 90 ? "expiring" : "ok",
        }
      })

      return NextResponse.json({
        summary: {
          totalSKUs: rows.length,
          outOfStock: rows.filter((r) => r.status === "out_of_stock").length,
          lowStock: rows.filter((r) => r.status === "low_stock").length,
          expiring: rows.filter((r) => r.status === "expiring").length,
          controlled: rows.filter((r) => r.is_controlled).length,
        },
        items: rows,
      })
    }

    if (report === "financial") {
      const sales = await db.select({
        id: sale.id, total_amount: sale.total_amount, discount_amount: sale.discount_amount,
        payment_method: sale.payment_method, created_at: sale.created_at,
      }).from(sale).where(and(
        eq(sale.status, "completed"),
        branchId ? eq(sale.branch_id, branchId) : undefined,
        fromUtc ? gte(sale.created_at, fromUtc) : undefined,
        toUtcExclusive ? lt(sale.created_at, toUtcExclusive) : undefined,
      ))

      const saleIds = sales.map((s) => s.id)
      const items = saleIds.length
        ? await db.select({
            sale_id: sale_item.sale_id, quantity: sale_item.quantity, line_total: sale_item.line_total,
            product_cost: product.cost_price, batch_cost: sql<string | null>`coalesce(${sale_item.unit_cost}, ${product_batch.cost_price})`,
          }).from(sale_item)
            .leftJoin(product, eq(product.id, sale_item.product_id))
            .leftJoin(product_batch, eq(product_batch.id, sale_item.batch_id))
            .where(inArray(sale_item.sale_id, saleIds))
        : []

      const profitBySale: Record<string, number> = {}
      for (const it of items) {
        if (!it.sale_id) continue
        const cost = it.batch_cost ?? it.product_cost
        const lineProfit = cost == null ? 0 : Number(it.line_total) - Number(cost) * it.quantity
        profitBySale[it.sale_id] = (profitBySale[it.sale_id] ?? 0) + lineProfit
      }

      let totalRevenue = 0, totalDiscounts = 0, transactions = 0, totalProfit = 0
      const monthlyMap: Record<string, { revenue: number; discounts: number; count: number; profit: number }> = {}
      for (const s of sales) {
        const amt = Number(s.total_amount), disc = Number(s.discount_amount)
        totalRevenue += amt; totalDiscounts += disc; transactions++
        const saleProfit = profitBySale[s.id] ?? 0
        totalProfit += saleProfit
        const month = toNairobiDate(s.created_at).slice(0, 7)
        if (!monthlyMap[month]) monthlyMap[month] = { revenue: 0, discounts: 0, count: 0, profit: 0 }
        monthlyMap[month].revenue += amt; monthlyMap[month].discounts += disc; monthlyMap[month].profit += saleProfit; monthlyMap[month].count++
      }

      return NextResponse.json({
        summary: { totalRevenue, totalDiscounts, transactions, avgOrderValue: transactions > 0 ? totalRevenue / transactions : 0, totalProfit },
        monthlyChart: Object.entries(monthlyMap).sort(([a], [b]) => a.localeCompare(b)).map(([month, v]) => ({ month, ...v })),
      })
    }

    return NextResponse.json({ error: "Unknown report type" }, { status: 400 })
  })
}
