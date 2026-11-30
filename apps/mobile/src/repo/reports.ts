import { and, eq, gte, lte, desc, isNotNull, sql, type SQL } from "drizzle-orm"
import { localSaleChannels } from "../features/insights/logic/channels"
import { db } from "../db/database"
import { sales, saleItems, products, productBatches, staff } from "../db/schema"

// ADR-014 — local repo for Dashboard/Reports. Return shapes match the online
// API field-for-field. Aggregation is done in JS over fetched rows rather
// than SQL GROUP BY — a single pharmacy's local dataset is small enough that
// this is simpler to keep correct than hand-rolled SQL aggregates, the same
// "small dataset, aggregate in code" approach already used by
// repo/inventory.ts's listLocalInventory(). The sale lines (with their batch
// and product cost) are read in ONE joined query per report rather than one
// query per sale and two per line.

function dateKey(ms: number): string {
  const d = new Date(ms)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`
}
function monthKey(ms: number): string {
  const d = new Date(ms)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`
}

interface CostedItem {
  saleId: string
  productId: string | null
  batchId: string | null
  productName: string
  quantity: number
  lineTotalCents: number
  batchCostCents: number | null
  productCost: number | null
}

/** Batch cost first, falling back to the product's own cost_price — matches
 *  CLAUDE.md's "gross profit + margin (batch cost → fallback to product
 *  cost)" rule exactly. */
function costCentsForItem(it: CostedItem): number {
  if (it.batchId && it.batchCostCents != null) return it.batchCostCents * it.quantity
  if (it.productId && it.productCost != null) return Math.round(it.productCost * 100) * it.quantity
  return 0
}

/** Every line of the sales matching `where`, with its batch + product cost, grouped by sale. */
async function itemsBySale(where: SQL | undefined): Promise<Map<string, CostedItem[]>> {
  const q = db
    .select({
      saleId: saleItems.saleId, productId: saleItems.productId, batchId: saleItems.batchId, productName: saleItems.productName,
      quantity: saleItems.quantity, lineTotalCents: saleItems.lineTotalCents,
      batchCostCents: productBatches.costPriceCents, productCost: products.costPrice,
    })
    .from(saleItems)
    .innerJoin(sales, eq(sales.id, saleItems.saleId))
    .leftJoin(productBatches, eq(productBatches.id, saleItems.batchId))
    .leftJoin(products, eq(products.productId, saleItems.productId))
  const rows = where ? await q.where(where) : await q
  const map = new Map<string, CostedItem[]>()
  for (const r of rows) {
    const list = map.get(r.saleId)
    if (list) list.push(r)
    else map.set(r.saleId, [r])
  }
  return map
}

export async function getLocalDashboard(branchId: string) {
  const todayStart = new Date(); todayStart.setHours(0, 0, 0, 0)
  const sevenDaysAgo = new Date(todayStart); sevenDaysAgo.setDate(sevenDaysAgo.getDate() - 6)

  const recentSales = await db.select().from(sales)
    .where(and(eq(sales.branchId, branchId), gte(sales.createdAt, sevenDaysAgo.getTime())))
    .orderBy(desc(sales.createdAt))

  const todaySales = recentSales.filter((s) => s.createdAt >= todayStart.getTime())
  const todayRevenueCents = todaySales.reduce((sum, s) => sum + s.totalAmountCents, 0)
  // Share of today's money paid by M-Pesa (a ratio; the dashboard shows it as %).
  const todayMpesaCents = todaySales.reduce((sum, s) => sum + localSaleChannels(s).mpesa, 0)

  const chartMap = new Map<string, { total: number; cash: number; mpesa: number; card: number; transactions: number }>()
  for (const s of recentSales) {
    const key = dateKey(s.createdAt)
    const entry = chartMap.get(key) ?? { total: 0, cash: 0, mpesa: 0, card: 0, transactions: 0 }
    const ch = localSaleChannels(s)
    entry.total += s.totalAmountCents
    entry.cash += ch.cash
    entry.mpesa += ch.mpesa
    entry.card += ch.card
    entry.transactions += 1
    chartMap.set(key, entry)
  }
  const chartData = Array.from(chartMap.entries()).map(([date, v]) => ({
    date, total: v.total / 100, cash: v.cash / 100, mpesa: v.mpesa / 100, card: v.card / 100, transactions: v.transactions,
  })).sort((a, b) => a.date.localeCompare(b.date))

  const todayItems = todaySales.length > 0 ? await itemsBySale(and(eq(sales.branchId, branchId), gte(sales.createdAt, todayStart.getTime()))) : new Map<string, CostedItem[]>()
  const itemsByProduct = new Map<string, { name: string; revenue: number; qty: number }>()
  for (const s of todaySales) {
    for (const it of todayItems.get(s.id) ?? []) {
      const key = it.productId ?? it.productName
      const entry = itemsByProduct.get(key) ?? { name: it.productName, revenue: 0, qty: 0 }
      entry.revenue += it.lineTotalCents
      entry.qty += it.quantity
      itemsByProduct.set(key, entry)
    }
  }
  const topProducts = Array.from(itemsByProduct.entries())
    .map(([product_id, v]) => ({ product_id, name: v.name, revenue: v.revenue / 100, qty: v.qty }))
    .sort((a, b) => b.revenue - a.revenue).slice(0, 5)

  const recentTransactions = recentSales.slice(0, 10).map((s) => ({
    id: s.id, receipt_number: s.receiptNumber ?? "", total_amount: s.totalAmountCents / 100,
    payment_method: s.paymentMethod, customer_name: s.customerName, created_at: new Date(s.createdAt).toISOString(),
  }))

  // Stock counts in SQL; expiry read alone so "≤ 90 days" keeps the JS date rule.
  const [counts] = await db
    .select({
      outOfStock: sql<number>`coalesce(sum(case when coalesce(${products.stockOnHand}, 0) <= 0 then 1 else 0 end), 0)`,
      lowStock: sql<number>`coalesce(sum(case when coalesce(${products.stockOnHand}, 0) > 0 and ${products.stockOnHand} <= ${products.reorderLevel} then 1 else 0 end), 0)`,
    })
    .from(products)
  const expiries = await db.select({ e: products.earliestExpiry }).from(products).where(isNotNull(products.earliestExpiry))
  const outOfStock = Number(counts?.outOfStock ?? 0)
  const lowStock = Number(counts?.lowStock ?? 0)
  const expiring = expiries.filter((p) => p.e && Math.ceil((new Date(p.e).getTime() - Date.now()) / 86_400_000) <= 90).length

  return {
    kpis: {
      todayRevenue: todayRevenueCents / 100,
      todayTransactions: todaySales.length,
      todayAvgBasket: todaySales.length > 0 ? todayRevenueCents / 100 / todaySales.length : 0,
      mpesaRate: todayRevenueCents > 0 ? todayMpesaCents / todayRevenueCents : 0,
    },
    chartData, topProducts, recentTransactions,
    alerts: { outOfStock, lowStock, expiring },
  }
}

export async function getLocalReport(opts: { type: "sales" | "inventory" | "financial"; from?: string; to?: string; branchId?: string | null }) {
  if (opts.type === "inventory") {
    const rows = await db.select().from(products)
    const items = rows.map((p) => {
      const days = p.earliestExpiry ? Math.ceil((new Date(p.earliestExpiry).getTime() - Date.now()) / 86_400_000) : null
      let status: "out_of_stock" | "low_stock" | "expiring" | "ok" = "ok"
      if ((p.stockOnHand ?? 0) <= 0) status = "out_of_stock"
      else if (p.stockOnHand! <= p.reorderLevel) status = "low_stock"
      else if (days != null && days <= 90) status = "expiring"
      return {
        product_id: p.productId, name: p.name, brand_name: p.brandName, strength: p.strength, dosage_form: p.dosageForm,
        stock_on_hand: p.stockOnHand, reorder_level: p.reorderLevel, base_unit: p.baseUnit, expiry_days: days,
        is_controlled: p.isControlled, selling_price: p.sellingPrice, cost_price: p.costPrice ?? null, status,
      }
    })
    return {
      summary: {
        totalSKUs: items.length,
        outOfStock: items.filter((i) => i.status === "out_of_stock").length,
        lowStock: items.filter((i) => i.status === "low_stock").length,
        expiring: items.filter((i) => i.status === "expiring").length,
        controlled: items.filter((i) => i.is_controlled).length,
      },
      items,
    }
  }

  const clauses = []
  if (opts.branchId) clauses.push(eq(sales.branchId, opts.branchId))
  if (opts.from) clauses.push(gte(sales.createdAt, new Date(opts.from).getTime()))
  if (opts.to) clauses.push(lte(sales.createdAt, new Date(opts.to).getTime()))
  const where = clauses.length > 0 ? and(...clauses) : undefined
  const rows = where ? await db.select().from(sales).where(where) : await db.select().from(sales)
  const lines = rows.length > 0 ? await itemsBySale(where) : new Map<string, CostedItem[]>()

  if (opts.type === "financial") {
    const totalRevenue = rows.reduce((s, r) => s + r.totalAmountCents, 0)
    const totalDiscounts = rows.reduce((s, r) => s + r.discountAmountCents, 0)
    let totalCostCents = 0
    for (const s of rows) {
      for (const it of lines.get(s.id) ?? []) totalCostCents += costCentsForItem(it)
    }
    const monthMap = new Map<string, { revenue: number; discounts: number; count: number }>()
    for (const s of rows) {
      const key = monthKey(s.createdAt)
      const entry = monthMap.get(key) ?? { revenue: 0, discounts: 0, count: 0 }
      entry.revenue += s.totalAmountCents; entry.discounts += s.discountAmountCents; entry.count += 1
      monthMap.set(key, entry)
    }
    const monthlyChart = Array.from(monthMap.entries()).map(([month, v]) => ({
      month, revenue: v.revenue / 100, discounts: v.discounts / 100, count: v.count, profit: (v.revenue - v.discounts) / 100,
    })).sort((a, b) => a.month.localeCompare(b.month))
    return {
      summary: {
        totalRevenue: totalRevenue / 100, totalDiscounts: totalDiscounts / 100, transactions: rows.length,
        avgOrderValue: rows.length > 0 ? totalRevenue / 100 / rows.length : 0,
        totalProfit: (totalRevenue - totalCostCents) / 100,
      },
      monthlyChart,
    }
  }

  // sales report
  const totalRevenue = rows.reduce((s, r) => s + r.totalAmountCents, 0)
  // By channel, split sales included at their real cash/M-Pesa parts.
  const channels = rows.map(localSaleChannels)
  const totalCash = channels.reduce((s, c) => s + c.cash, 0)
  const totalMpesa = channels.reduce((s, c) => s + c.mpesa, 0)
  const totalCard = channels.reduce((s, c) => s + c.card, 0)
  const totalDiscount = rows.reduce((s, r) => s + r.discountAmountCents, 0)

  const dailyMap = new Map<string, { revenue: number; cash: number; mpesa: number; card: number; count: number }>()
  const cashierMap = new Map<string, { revenue: number; count: number }>()
  const productMap = new Map<string, { name: string; qty: number; revenue: number; cost: number }>()
  let totalCostCents = 0

  const staffNameCache = new Map<string, string>()
  async function cashierName(cashierId: string | null): Promise<string> {
    if (!cashierId) return "—"
    if (staffNameCache.has(cashierId)) return staffNameCache.get(cashierId)!
    const [row] = await db.select({ fullName: staff.fullName }).from(staff).where(eq(staff.id, cashierId)).limit(1)
    const name = row?.fullName ?? "—"
    staffNameCache.set(cashierId, name)
    return name
  }

  for (const s of rows) {
    const dKey = dateKey(s.createdAt)
    const dEntry = dailyMap.get(dKey) ?? { revenue: 0, cash: 0, mpesa: 0, card: 0, count: 0 }
    const ch = localSaleChannels(s)
    dEntry.revenue += s.totalAmountCents
    dEntry.cash += ch.cash
    dEntry.mpesa += ch.mpesa
    dEntry.card += ch.card
    dEntry.count += 1
    dailyMap.set(dKey, dEntry)

    const name = await cashierName(s.cashierId)
    const cEntry = cashierMap.get(name) ?? { revenue: 0, count: 0 }
    cEntry.revenue += s.totalAmountCents; cEntry.count += 1
    cashierMap.set(name, cEntry)

    for (const it of lines.get(s.id) ?? []) {
      const costCents = costCentsForItem(it)
      totalCostCents += costCents
      const key = it.productId ?? it.productName
      const pEntry = productMap.get(key) ?? { name: it.productName, qty: 0, revenue: 0, cost: 0 }
      pEntry.qty += it.quantity; pEntry.revenue += it.lineTotalCents; pEntry.cost += costCents
      productMap.set(key, pEntry)
    }
  }

  const transactions = await Promise.all(rows.sort((a, b) => b.createdAt - a.createdAt).slice(0, 100).map(async (s) => {
    const itemCount = lines.get(s.id)?.length ?? 0
    return {
      id: s.id, receipt_number: s.receiptNumber ?? "", created_at: new Date(s.createdAt).toISOString(),
      payment_method: s.paymentMethod, total_amount: s.totalAmountCents / 100, discount_amount: s.discountAmountCents / 100,
      cashier: await cashierName(s.cashierId), item_count: itemCount,
    }
  }))

  return {
    summary: {
      totalRevenue: totalRevenue / 100, totalCash: totalCash / 100, totalMpesa: totalMpesa / 100, totalCard: totalCard / 100,
      totalDiscount: totalDiscount / 100, transactionCount: rows.length,
      totalCost: totalCostCents / 100, totalProfit: (totalRevenue - totalCostCents) / 100,
    },
    dailyChart: Array.from(dailyMap.entries()).map(([date, v]) => ({
      date, revenue: v.revenue / 100, cash: v.cash / 100, mpesa: v.mpesa / 100, card: v.card / 100, count: v.count,
    })).sort((a, b) => a.date.localeCompare(b.date)),
    byCashier: Array.from(cashierMap.entries()).map(([name, v]) => ({ name, revenue: v.revenue / 100, count: v.count })),
    topProducts: Array.from(productMap.entries()).map(([, v]) => ({
      name: v.name, qty: v.qty, revenue: v.revenue / 100, cost: v.cost / 100,
      profit: (v.revenue - v.cost) / 100, margin: v.revenue > 0 ? (v.revenue - v.cost) / v.revenue : null,
    })).sort((a, b) => b.revenue - a.revenue),
    transactions,
  }
}
