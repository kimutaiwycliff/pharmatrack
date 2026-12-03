import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { eq } from "drizzle-orm"
import { withTenant, product } from "@pharmatrack/db"
import { toCSV } from "@pharmatrack/core"
import { getTenantContext, requireActiveSubscription } from "@/lib/auth/helpers"
import { zUuid } from "@/lib/api/validation"
import { apiError, zodErrorResponse } from "@/lib/api/errors"
import { forbidden } from "@/lib/api-auth"
import { resolveBranchScope } from "@/lib/inventory/aggregate"
import { STOCK_KINDS } from "@/lib/stock/ledger"
import { KIND_LABEL, loadMovementSummary, loadMovements } from "@/lib/stock/movements"

const day = z.string().regex(/^\d{4}-\d{2}-\d{2}$/, "Use YYYY-MM-DD")
const querySchema = z.object({
  product_id: zUuid(),
  branch_id: zUuid().nullish(),
  batch_id: zUuid().nullish(),
  kind: z.array(z.enum(STOCK_KINDS)).max(STOCK_KINDS.length).optional(),
  from: day.nullish(),
  to: day.nullish(),
  limit: z.coerce.number().int().min(1).max(200).default(50),
  offset: z.coerce.number().int().min(0).default(0),
  format: z.enum(["json", "csv"]).default("json"),
})

/** GET /api/inventory/movements?product_id=… — the product's stock card (ADR-024). */
export async function GET(request: NextRequest) {
  const ctx = await getTenantContext()
  if (!ctx) return apiError("Unauthorized", 401)
  const subErr = await requireActiveSubscription(ctx.organizationId)
  if (subErr) return subErr
  if (!ctx.permissions.includes("products.view")) return forbidden("products.view")

  const sp = new URL(request.url).searchParams
  const parsed = querySchema.safeParse({
    product_id: sp.get("product_id"),
    branch_id: sp.get("branch_id"),
    batch_id: sp.get("batch_id"),
    kind: sp.getAll("kind").length ? sp.getAll("kind") : undefined,
    from: sp.get("from"),
    to: sp.get("to"),
    limit: sp.get("limit") ?? undefined,
    offset: sp.get("offset") ?? undefined,
    format: sp.get("format") ?? undefined,
  })
  if (!parsed.success) return zodErrorResponse(parsed.error)
  const q = parsed.data
  const branchId = resolveBranchScope(ctx, q.branch_id ?? null)
  const csv = q.format === "csv"

  const out = await withTenant(ctx, async (db) => {
    const [p] = await db.select({ name: product.name, base_unit: product.base_unit }).from(product)
      .where(eq(product.id, q.product_id)).limit(1)
    const list = await loadMovements(db, {
      productId: q.product_id, branchId, batchId: q.batch_id, kinds: q.kind, from: q.from, to: q.to,
      limit: csv ? 100_000 : q.limit, offset: csv ? 0 : q.offset,
    })
    const summary = csv ? null : await loadMovementSummary(db, { productId: q.product_id, branchId, from: q.from, to: q.to })
    return { product: p ?? null, summary, ...list }
  })

  if (csv) {
    const headers = ["date", "branch", "what", "batch", "expiry", "before", "change", "after_batch", "stock_after", "reference", "note", "by", "rebuilt"]
    const rows = out.rows.map((r) => [
      new Date(r.created_at).toLocaleString("en-KE", { timeZone: "Africa/Nairobi" }),
      r.branch_name ?? "", KIND_LABEL[r.kind] ?? r.kind, r.batch_number ?? "", r.expiry_date ?? "",
      r.quantity_before, r.quantity_delta, r.quantity_after, r.balance_after,
      r.source_ref ?? "", r.note ?? "", r.actor_name ?? "", r.backfilled ? "yes" : "",
    ])
    const name = (out.product?.name ?? "product").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "")
    return new NextResponse(toCSV(headers, rows), {
      headers: { "Content-Type": "text/csv; charset=utf-8", "Content-Disposition": `attachment; filename="stock-card-${name}.csv"` },
    })
  }
  return NextResponse.json({ product: out.product, branch_id: branchId, summary: out.summary, movements: out.rows, total: out.total })
}
