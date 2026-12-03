import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { inArray } from "drizzle-orm"
import { withTenant, product } from "@pharmatrack/db"
import { getApiContext } from "@/lib/api-auth"
import { zUuid } from "@/lib/api/validation"
import { zodErrorResponse } from "@/lib/api/errors"
import { resolveBranchScope } from "@/lib/inventory/aggregate"
import { claimFor, idempotent, readIdempotencyKey } from "@/lib/api/idempotency"
import { invalidateBarcodeCache } from "@/lib/products/barcodeCache"
import {
  InvoiceError, invoiceErrorBody, invoiceHeaderSchema, recordSupplierInvoice, requireInvoiceNumber, type InvoiceLine,
} from "@/lib/purchasing/invoices"
import { listInvoices } from "@/lib/purchasing/invoiceQueries"

const day = z.string().regex(/^\d{4}-\d{2}-\d{2}$/)
const listSchema = z.object({
  branch_id: zUuid().nullish(),
  supplier_id: zUuid().nullish(),
  q: z.string().trim().max(80).nullish(),
  from: day.nullish(),
  to: day.nullish(),
  flagged: z.enum(["1"]).nullish(),
  limit: z.coerce.number().int().min(1).max(100).default(30),
  offset: z.coerce.number().int().min(0).default(0),
})

/** GET /api/supplier-invoices — deliveries received, newest first (ADR-025). */
export async function GET(request: NextRequest) {
  const ctx = await getApiContext({ permission: ["purchasing.manage", "purchasing.receive", "stock.receive"] })
  if ("error" in ctx) return ctx.error
  const sp = new URL(request.url).searchParams
  const parsed = listSchema.safeParse(Object.fromEntries(sp.entries()))
  if (!parsed.success) return zodErrorResponse(parsed.error)
  const q = parsed.data
  const out = await withTenant(ctx, (db) => listInvoices(db, {
    branchId: resolveBranchScope(ctx, q.branch_id ?? null), supplierId: q.supplier_id, q: q.q || null,
    from: q.from, to: q.to, flagged: q.flagged === "1", limit: q.limit, offset: q.offset,
  }, ctx.permissions.includes("cost.view")))
  return NextResponse.json(out)
}

const lineSchema = z.object({
  product_id: zUuid(),
  batch_number: z.string().trim().min(1).max(80),
  expiry_date: day,
  packs: z.number().int().positive().max(1_000_000),
  /** Cost per pack as on the invoice; omitted = not entered. */
  pack_cost: z.number().nonnegative().max(10_000_000).nullish(),
})
const receiveSchema = z.object({
  branch_id: zUuid(),
  supplier_id: zUuid().nullish(),
  invoice: invoiceHeaderSchema,
  lines: z.array(lineSchema).min(1).max(500),
})

/**
 * POST /api/supplier-invoices — receive a delivery without a purchase order
 * (the Receive stock page). The whole invoice goes in at once, or not at all.
 */
export async function POST(request: NextRequest) {
  const ctx = await getApiContext({ permission: "stock.receive" })
  if ("error" in ctx) return ctx.error
  const idem = readIdempotencyKey(request)
  if ("error" in idem) return idem.error
  const parsed = receiveSchema.safeParse(await request.json())
  if (!parsed.success) return zodErrorResponse(parsed.error)
  const d = parsed.data
  if (ctx.branchLocked && ctx.branchId && d.branch_id !== ctx.branchId) {
    return NextResponse.json({ error: "You can only receive stock at your own branch" }, { status: 403 })
  }

  try {
    requireInvoiceNumber(d.invoice, request)
    const out = await withTenant(ctx, (db) => idempotent(db, claimFor(ctx.organizationId, idem.key, "supplier_invoice.receive"), async () => {
      const ids = [...new Set(d.lines.map((l) => l.product_id))]
      const products = await db.select({
        id: product.id, name: product.name, strength: product.strength, units_per_pack: product.units_per_pack,
        pack_label: product.pack_label, gtin: product.gtin, barcode_raw: product.barcode_raw,
      }).from(product).where(inArray(product.id, ids))
      const pMap = new Map(products.map((p) => [p.id, p]))
      const lines: InvoiceLine[] = d.lines.map((l) => {
        const p = pMap.get(l.product_id)
        if (!p) throw new InvoiceError(400, "One of the products no longer exists")
        return {
          product_id: p.id, product_name: p.name, product_strength: p.strength,
          batch_number: l.batch_number, expiry_date: l.expiry_date, packs: l.packs,
          units_per_pack: p.units_per_pack, pack_label: p.pack_label, pack_cost: l.pack_cost ?? null,
        }
      })
      const { invoice, batchIds } = await recordSupplierInvoice(db, ctx, {
        branchId: d.branch_id, supplierId: d.supplier_id ?? null, header: d.invoice, lines,
      })
      return {
        status: 201,
        body: { invoice: { id: invoice.id, invoice_number: invoice.invoice_number }, batches: batchIds.length },
        after: products.flatMap((p) => [p.gtin, p.barcode_raw]),
      }
    }))
    if (out.after) await invalidateBarcodeCache(ctx.organizationId, out.after)
    return NextResponse.json(out.body, { status: out.status })
  } catch (err) {
    if (err instanceof InvoiceError) return NextResponse.json(invoiceErrorBody(err), { status: err.status })
    throw err
  }
}
