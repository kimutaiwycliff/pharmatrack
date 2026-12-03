import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { and, eq, inArray } from "drizzle-orm"
import { product_stock, withTenant } from "@pharmatrack/db"
import { zUuid } from "@/lib/api/validation"
import { getDeviceContext } from "@/lib/sync/device-auth"
import { reservedByOrders } from "@/lib/sync/allocation"

// GET /api/sync/stock?ids=<uuid>,<uuid> — live stock for an online till that
// is about to refuse a sale (ADR-023). Returns the shared pool per product:
// branch stock less units held for cashier-station orders awaiting payment.
// The till then replaces its local figure (minus its own unsynced sales).
const schema = z.array(zUuid()).min(1).max(50)

export async function GET(request: NextRequest) {
  const ctx = await getDeviceContext(request)
  if ("error" in ctx) return ctx.error
  const parsed = schema.safeParse((request.nextUrl.searchParams.get("ids") ?? "").split(",").filter(Boolean))
  if (!parsed.success) return NextResponse.json({ error: "Invalid request", code: "invalid" }, { status: 400 })
  const ids = [...new Set(parsed.data)]
  const out = await withTenant(ctx.tenant, async (db) => {
    const rows = await db.select({
      product_id: product_stock.product_id, stock_on_hand: product_stock.stock_on_hand, earliest_expiry: product_stock.earliest_expiry,
    }).from(product_stock).where(and(eq(product_stock.branch_id, ctx.branchId), inArray(product_stock.product_id, ids)))
    const held = await reservedByOrders(db, ctx.branchId, ids)
    const byId = new Map(rows.map((r) => [r.product_id, r]))
    return ids.map((id) => {
      const r = byId.get(id)
      return {
        product_id: id,
        stock: Math.max(0, (r?.stock_on_hand ?? 0) - (held.get(id) ?? 0)),
        earliest_expiry: r?.earliest_expiry ?? null,
      }
    })
  })
  return NextResponse.json({ items: out })
}
