import { and, eq, gte, isNotNull } from "drizzle-orm"
import { sale, sale_item, type DrizzleDB } from "@pharmatrack/db"

// "Low stock" means a product that SELLS and is running down. Every product has a
// reorder level (10 unless set), so a pharmacy that imported its whole catalogue saw
// hundreds of slow movers flagged at once (one: 537 of 1,321) and stopped looking.
// A product counts as low only if it sold at the branch in the last 90 days.
// Out of stock is unchanged: zero on hand is always shown.

export const LOW_STOCK_SALES_WINDOW_DAYS = 90
const DEFAULT_REORDER_LEVEL = 10

/** Products sold at [branchId] (every branch when null) in the last 90 days. */
export async function recentlySoldProductIds(db: DrizzleDB, branchId: string | null, now = new Date()): Promise<Set<string>> {
  const since = new Date(now.getTime() - LOW_STOCK_SALES_WINDOW_DAYS * 86_400_000)
  const rows = await db.selectDistinct({ id: sale_item.product_id }).from(sale_item)
    .innerJoin(sale, eq(sale.id, sale_item.sale_id))
    .where(and(gte(sale.created_at, since), eq(sale.status, "completed"), isNotNull(sale_item.product_id),
      branchId ? eq(sale.branch_id, branchId) : undefined))
  return new Set(rows.map((r) => r.id).filter((x): x is string => !!x))
}

/** In stock, at or below its reorder level, and selling. */
export function isLowStock(stockOnHand: number | null | undefined, reorderLevel: number | null | undefined, soldRecently: boolean): boolean {
  const stock = stockOnHand ?? 0
  return stock > 0 && stock <= (reorderLevel ?? DEFAULT_REORDER_LEVEL) && soldRecently
}
