import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { and, eq, asc } from "drizzle-orm"
import { withTenant, product, product_batch, branch, audit_log } from "@pharmatrack/db"
import { getTenantContext, requireActiveSubscription } from "@/lib/auth/helpers"
import { canViewCost, omitCost } from "@/lib/auth/costVisibility"
import { zUuid } from "@/lib/api/validation"
import { redis } from "@/lib/redis"
import { apiError, zodErrorResponse } from "@/lib/api/errors"
import { forbidden } from "@/lib/api-auth"
import { resolveBranchScope } from "@/lib/inventory/aggregate"
import { claimFor, idempotent, readIdempotencyKey } from "@/lib/api/idempotency"
import { tagStockChange } from "@/lib/stock/ledger"

const createBatchSchema = z.object({
  product_id: zUuid(),
  branch_id: zUuid(),
  batch_number: z.string().min(1),
  expiry_date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/, "Use YYYY-MM-DD format"),
  manufactured_date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional(),
  quantity_received: z.number().int().positive(),
  // null = "no cost entered" (cost is optional on Receive Stock); rejecting it
  // used to fail the whole line with a misleading "check your connection".
  cost_price: z.number().nonnegative().nullish(),
  supplier_id: zUuid().optional(),
  notes: z.string().optional(),
})

const updateBatchSchema = z.object({
  id: zUuid(),
  expiry_date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/, "Use YYYY-MM-DD format").optional(),
  batch_number: z.string().trim().min(1).optional(),
  cost_price: z.number().nonnegative().nullable().optional(),
}).refine(
  (d) => d.expiry_date !== undefined || d.batch_number !== undefined || d.cost_price !== undefined,
  { message: "Nothing to update" },
)

export async function GET(request: NextRequest) {
  const { searchParams } = new URL(request.url)
  const productId = searchParams.get("product_id")
  const branchId = searchParams.get("branch_id")
  if (!productId) return apiError("product_id required")

  const ctx = await getTenantContext()
  if (!ctx) return apiError("Unauthorized", 401)
  const subErr = await requireActiveSubscription(ctx.organizationId)
  if (subErr) return subErr

  // No branch → every branch's batches ("All branches" view), each tagged
  // with its branch name; branch-locked staff are always pinned to their own.
  const scopedBranch = resolveBranchScope(ctx, branchId)
  const found = await withTenant(ctx, (db) =>
    db.select({ row: product_batch, branch_name: branch.name }).from(product_batch)
      .leftJoin(branch, eq(branch.id, product_batch.branch_id))
      .where(and(eq(product_batch.product_id, productId), scopedBranch ? eq(product_batch.branch_id, scopedBranch) : undefined))
      .orderBy(asc(product_batch.expiry_date)),
  )
  const rows = found.map(({ row, branch_name }) => ({ ...row, branch_name }))
  const batches = canViewCost(ctx) ? rows : rows.map(omitCost)
  return NextResponse.json({ batches })
}

export async function POST(request: NextRequest) {
  const ctx = await getTenantContext()
  if (!ctx) return apiError("Unauthorized", 401)
  const subErr = await requireActiveSubscription(ctx.organizationId)
  if (subErr) return subErr
  if (!ctx.permissions.includes("stock.receive")) return forbidden("stock.receive")

  const idem = readIdempotencyKey(request)
  if ("error" in idem) return idem.error
  const parsed = createBatchSchema.safeParse(await request.json())
  if (!parsed.success) return zodErrorResponse(parsed.error)
  const d = parsed.data

  // A retried submission (same Idempotency-Key) gets the first answer back
  // instead of a second batch.
  const out = await withTenant(ctx, (db) => idempotent(db, claimFor(ctx.organizationId, idem.key, "batch.create"), async () => {
    await tagStockChange(db, { kind: "receive", actorId: ctx.userId, note: d.notes?.trim() || null })
    const [b] = await db.insert(product_batch).values({
      organization_id: ctx.organizationId,
      product_id: d.product_id,
      branch_id: d.branch_id,
      supplier_id: d.supplier_id ?? null,
      batch_number: d.batch_number,
      expiry_date: d.expiry_date,
      quantity_received: d.quantity_received,
      quantity_remaining: d.quantity_received,
      cost_price: d.cost_price == null ? null : String(d.cost_price),
      received_by: ctx.userId,
    }).returning()
    return { status: 201, body: { batch: b } }
  }))
  if (out.replayed) return NextResponse.json(out.body, { status: out.status })

  // Best-effort cache invalidation for this product's barcodes at this branch.
  if (redis) {
    try {
      const [p] = await withTenant(ctx, (db) =>
        db.select({ gtin: product.gtin, barcode_raw: product.barcode_raw }).from(product).where(eq(product.id, d.product_id)).limit(1),
      )
      const keys = [p?.gtin, p?.barcode_raw].filter(Boolean) as string[]
      for (const k of keys) await redis.del(`product:${ctx.organizationId}:${d.branch_id}:${k}`)
    } catch {}
  }

  return NextResponse.json(out.body, { status: out.status })
}

// Edit a batch's metadata (expiry date, batch number, cost). Quantity is NOT
// editable here — stock changes go through /api/inventory/adjust for the audit
// trail. RLS scopes the update to the caller's org.
export async function PATCH(request: NextRequest) {
  const ctx = await getTenantContext()
  if (!ctx) return apiError("Unauthorized", 401)
  const subErr = await requireActiveSubscription(ctx.organizationId)
  if (subErr) return subErr
  if (!ctx.permissions.includes("stock.receive")) return forbidden("stock.receive")

  const parsed = updateBatchSchema.safeParse(await request.json())
  if (!parsed.success) return zodErrorResponse(parsed.error)
  const d = parsed.data

  const set: Partial<typeof product_batch.$inferInsert> = {}
  if (d.expiry_date !== undefined) set.expiry_date = d.expiry_date
  if (d.batch_number !== undefined) set.batch_number = d.batch_number
  // Correcting an already-recorded batch's cost is "browsing", not the one-off
  // entry receiving allows — restrict it like every other cost edit.
  if (d.cost_price !== undefined && canViewCost(ctx)) set.cost_price = d.cost_price === null ? null : String(d.cost_price)

  // Quantity never changes here, so the stock ledger doesn't see it: record
  // what was edited, from what, in the audit log instead.
  const updated = await withTenant(ctx, async (db) => {
    const [before] = await db.select().from(product_batch).where(eq(product_batch.id, d.id)).limit(1)
    if (!before) return null
    const [after] = await db.update(product_batch).set(set).where(eq(product_batch.id, d.id)).returning()
    if (!after) return null
    const diff: Record<string, { from: unknown; to: unknown }> = {}
    for (const key of Object.keys(set) as Array<keyof typeof set>) {
      if (before[key as keyof typeof before] !== after[key as keyof typeof after]) {
        diff[key] = { from: before[key as keyof typeof before], to: after[key as keyof typeof after] }
      }
    }
    if (Object.keys(diff).length) {
      await db.insert(audit_log).values({
        organization_id: ctx.organizationId, actor_id: ctx.userId, action: "batch.edit",
        entity: "product_batch", entity_id: d.id,
        diff: { product_id: after.product_id, batch_number: after.batch_number, changes: diff },
      })
    }
    return after
  })
  if (!updated) return apiError("Batch not found", 404)

  // Cost/expiry feed barcode-lookup responses — clear that product's cache.
  if (redis) {
    try {
      const [p] = await withTenant(ctx, (db) =>
        db.select({ gtin: product.gtin, barcode_raw: product.barcode_raw }).from(product).where(eq(product.id, updated.product_id)).limit(1),
      )
      const keys = [p?.gtin, p?.barcode_raw].filter(Boolean) as string[]
      for (const k of keys) await redis.del(`product:${ctx.organizationId}:${updated.branch_id}:${k}`)
    } catch {}
  }

  return NextResponse.json({ batch: canViewCost(ctx) ? updated : omitCost(updated) })
}
