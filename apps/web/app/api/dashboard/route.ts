import { NextRequest, NextResponse } from "next/server"
import { and, desc, eq, gte, lte } from "drizzle-orm"
import { withTenant, sale, sale_item, product_stock } from "@pharmatrack/db"
import { addChannels, channelsTotal, emptyChannels, type ChannelCents } from "@pharmatrack/core"
import { getTenantContext, requireActiveSubscription } from "@/lib/auth/helpers"
import { loadSaleChannels } from "@/lib/payments/channels"
import { mergeAcrossBranches, resolveBranchScope } from "@/lib/inventory/aggregate"
import { isLowStock, recentlySoldProductIds } from "@/lib/stock/lowStock"

// Nairobi is UTC+3
const TZ_OFFSET_MS = 3 * 60 * 60 * 1000
function nairobiDate(utcMs: number) {
  return new Date(utcMs + TZ_OFFSET_MS).toISOString().slice(0, 10)
}
function dayBounds(dateStr: string): [Date, Date] {
  return [new Date(`${dateStr}T00:00:00+03:00`), new Date(`${dateStr}T23:59:59.999+03:00`)]
}

export async function GET(request: NextRequest) {
  const requestedBranch = new URL(request.url).searchParams.get("branch_id")

  const ctx = await getTenantContext()
  if (!ctx) return NextResponse.json({ error: "Unauthorized" }, { status: 401 })
  if (!ctx.permissions.includes("dashboard.view")) return NextResponse.json({ error: "Forbidden" }, { status: 403 })
  // null → "All branches" (org-wide totals).
  const branchId = resolveBranchScope(ctx, requestedBranch)
  const inBranch = branchId ? eq(sale.branch_id, branchId) : undefined
  const subErr = await requireActiveSubscription(ctx.organizationId)
  if (subErr) return subErr

  const todayStr = nairobiDate(Date.now())
  const [todayStart, todayEnd] = dayBounds(todayStr)

  const last7: string[] = []
  for (let i = 6; i >= 0; i--) last7.push(nairobiDate(Date.now() - i * 86_400_000))
  const chartStart = new Date(`${last7[0]}T00:00:00+03:00`)
  const chartEnd = new Date(`${last7[6]}T23:59:59.999+03:00`)
  const thirtyDaysAgo = new Date(Date.now() - 30 * 86_400_000)

  return withTenant(ctx, async (db) => {
    const sales = await db.select({
      id: sale.id, total_amount: sale.total_amount, payment_method: sale.payment_method,
      created_at: sale.created_at, receipt_number: sale.receipt_number,
    }).from(sale)
      .where(and(inBranch, eq(sale.status, "completed"), gte(sale.created_at, chartStart), lte(sale.created_at, chartEnd)))
      .orderBy(desc(sale.created_at))

    // KPIs — today only
    const todaySales = sales.filter((s) => s.created_at >= todayStart && s.created_at <= todayEnd)
    const todayRevenue = todaySales.reduce((sum, s) => sum + Number(s.total_amount), 0)
    const todayTransactions = todaySales.length
    const todayAvgBasket = todayTransactions > 0 ? todayRevenue / todayTransactions : 0
    // Money by channel from the payment rows: a split sale counts only its
    // real M-Pesa part toward the M-Pesa share (it used to count in full),
    // and card sales get their own bucket.
    const channels = await loadSaleChannels(db, sales)
    const today = todaySales.reduce((acc, s) => addChannels(acc, channels.get(s.id) ?? emptyChannels()), emptyChannels())
    // Takings: money in hand. Credit (ADR-026) is sold but not yet paid.
    const todayPaid = channelsTotal(today) - today.credit
    const share = (c: number) => (todayPaid > 0 ? (c / todayPaid) * 100 : 0)
    const mpesaRate = share(today.mpesa)
    const paymentMix = { cash: today.cash / 100, mpesa: today.mpesa / 100, card: today.card / 100, credit: today.credit / 100, unallocated: today.unallocated / 100 }

    // Chart — group by Nairobi date (channel sums in cents, KES on output)
    const byDate: Record<string, { total: number; transactions: number; paid: ChannelCents }> = {}
    for (const d of last7) byDate[d] = { total: 0, transactions: 0, paid: emptyChannels() }
    for (const s of sales) {
      const d = nairobiDate(new Date(s.created_at).getTime())
      const e = byDate[d]
      if (!e) continue
      e.total += Number(s.total_amount)
      e.transactions += 1
      e.paid = addChannels(e.paid, channels.get(s.id) ?? emptyChannels())
    }
    const chartData = last7.map((date) => {
      const e = byDate[date]!
      return { date, total: e.total, transactions: e.transactions, cash: e.paid.cash / 100, mpesa: e.paid.mpesa / 100, card: e.paid.card / 100, credit: e.paid.credit / 100 }
    })

    const recentTransactions = sales.slice(0, 8).map((s) => ({
      id: s.id, receipt_number: s.receipt_number, total_amount: Number(s.total_amount),
      payment_method: s.payment_method, customer_name: null, created_at: s.created_at,
    }))

    // Top 5 products by revenue — last 30 days
    const topItems = await db.select({
      product_id: sale_item.product_id, product_name: sale_item.product_name,
      line_total: sale_item.line_total, quantity: sale_item.quantity,
    }).from(sale_item)
      .innerJoin(sale, eq(sale.id, sale_item.sale_id))
      .where(and(inBranch, eq(sale.status, "completed"), gte(sale.created_at, thirtyDaysAgo)))

    const productTotals: Record<string, { name: string; revenue: number; qty: number }> = {}
    for (const item of topItems) {
      const key = item.product_id ?? item.product_name
      const entry = productTotals[key] ?? { name: item.product_name, revenue: 0, qty: 0 }
      entry.revenue += Number(item.line_total)
      entry.qty += Number(item.quantity)
      productTotals[key] = entry
    }
    const topProducts = Object.entries(productTotals)
      .sort((a, b) => b[1].revenue - a[1].revenue).slice(0, 5)
      .map(([product_id, v]) => ({ product_id, ...v }))

    // Inventory alerts
    const stockRows = await db.select({
      product_id: product_stock.product_id, branch_id: product_stock.branch_id, batch_count: product_stock.batch_count,
      stock_on_hand: product_stock.stock_on_hand, reorder_level: product_stock.reorder_level, earliest_expiry: product_stock.earliest_expiry,
    }).from(product_stock).where(and(branchId ? eq(product_stock.branch_id, branchId) : undefined, eq(product_stock.is_active, true)))
    const stockData = branchId ? stockRows : mergeAcrossBranches(stockRows)

    let outOfStock = 0, lowStock = 0, expiring = 0
    const warnMs = 90 * 86_400_000
    const sold = await recentlySoldProductIds(db, branchId)
    for (const p of stockData) {
      const stock = p.stock_on_hand ?? 0
      if (stock === 0) outOfStock++
      else if (isLowStock(stock, p.reorder_level, !!p.product_id && sold.has(p.product_id))) lowStock++
      if (p.earliest_expiry) {
        const days = new Date(p.earliest_expiry).getTime() - Date.now()
        if (days <= warnMs) expiring++
      }
    }

    return NextResponse.json({
      kpis: { todayRevenue, todayTransactions, todayAvgBasket, mpesaRate, cardRate: share(today.card) },
      paymentMix,
      chartData, topProducts, recentTransactions, alerts: { outOfStock, lowStock, expiring },
    })
  })
}
