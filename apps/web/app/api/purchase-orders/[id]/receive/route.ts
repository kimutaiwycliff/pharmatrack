import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { eq, inArray, sql } from "drizzle-orm"
import { withTenant, purchase_order, purchase_order_item, product, audit_log } from "@pharmatrack/db"
import { getApiContext } from "@/lib/api-auth"
import { zUuid } from "@/lib/api/validation"
import { loadPurchaseOrder } from "@/lib/purchasing/load"
import { invalidateBarcodeCache } from "@/lib/products/barcodeCache"
import { claimFor, idempotent, readIdempotencyKey } from "@/lib/api/idempotency"
import {
  InvoiceError, invoiceErrorBody, invoiceHeaderSchema, nairobiToday, recordSupplierInvoice, requireInvoiceNumber,
  type InvoiceLine,
} from "@/lib/purchasing/invoices"

const batchSchema = z.object({
  batch_number: z.string().trim().min(1).max(80),
  expiry_date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/),
  quantity: z.number().int().positive().max(1_000_000), // packs
  unit_cost: z.number().nonnegative().nullable().optional(), // per pack
  /** Free packs from the supplier (a bonus offer): cost 0, and they don't
   *  count towards what was ordered. */
  bonus: z.boolean().optional(),
})
const receiveSchema = z.object({
  lines: z.array(z.object({ item_id: zUuid(), batches: z.array(batchSchema).min(1).max(20) })).max(500).default([]),
  /** Items on the invoice that weren't on the order (substitutes, extras). */
  extras: z.array(z.object({ product_id: zUuid(), batches: z.array(batchSchema).min(1).max(20) })).max(200).default([]),
  /** Mark the order fully received even if some lines came short. */
  close: z.boolean().optional(),
  /** The supplier's invoice for this delivery (ADR-025). Older Android apps
   *  don't send it; they get today's date and no number. */
  invoice: invoiceHeaderSchema.optional(),
}).refine((d) => d.lines.length + d.extras.length > 0, { message: "Tick at least one item that arrived" })

// POST /api/purchase-orders/:id/receive — check in a delivery against the PO.
// The delivery is recorded as one supplier invoice; each batch becomes a
// product_batch (packs → base units, cost per pack → per base unit) linked to
// its PO line and the invoice, all in one transaction.
export async function POST(request: NextRequest, { params }: { params: Promise<{ id: string }> }) {
  const { id } = await params
  const ctx = await getApiContext({ permission: "purchasing.receive" })
  if ("error" in ctx) return ctx.error
  const idem = readIdempotencyKey(request)
  if ("error" in idem) return idem.error
  const parsed = receiveSchema.safeParse(await request.json())
  if (!parsed.success) return NextResponse.json({ error: parsed.error.issues[0]?.message ?? "Invalid request" }, { status: 400 })
  const { lines, extras, close } = parsed.data
  const header = parsed.data.invoice ?? { invoice_date: nairobiToday() }
  const canSeeCost = ctx.permissions.includes("cost.view")

  try {
    requireInvoiceNumber(header, request)
    // A retried submission (same Idempotency-Key) gets the first answer back
    // instead of booking the delivery in twice.
    const out = await withTenant(ctx, (db) => idempotent(db, claimFor(ctx.organizationId, idem.key, `po.receive:${id}`), async () => {
      const [po] = await db.select().from(purchase_order).where(eq(purchase_order.id, id)).limit(1)
      if (!po) throw new InvoiceError(404, "Purchase order not found")
      if (po.status === "received" || po.status === "cancelled") throw new InvoiceError(409, `This order is already ${po.status}`)

      const items = await db.select().from(purchase_order_item).where(eq(purchase_order_item.purchase_order_id, id))
      const itemMap = new Map(items.map((i) => [i.id, i]))
      const invoiceLines: InvoiceLine[] = []
      const packsByItem = new Map<string, number>()
      for (const line of lines) {
        const item = itemMap.get(line.item_id)
        if (!item) throw new InvoiceError(400, "A line doesn't belong to this order")
        if (!item.product_id) throw new InvoiceError(409, `${item.product_name} was deleted — it can't be received`)
        for (const b of line.batches) {
          invoiceLines.push({
            product_id: item.product_id, product_name: item.product_name, product_strength: item.product_strength,
            batch_number: b.batch_number, expiry_date: b.expiry_date, packs: b.quantity,
            units_per_pack: item.units_per_pack, pack_label: item.pack_label,
            // Invoice cost per pack as entered; otherwise the PO's expected cost
            // (so staff who can't see costs never have to type one).
            pack_cost: b.bonus ? 0 : b.unit_cost ?? (item.unit_cost == null ? null : Number(item.unit_cost)),
            purchase_order_item_id: item.id,
          })
          // Free packs are extra: they don't fill the order line.
          if (!b.bonus) packsByItem.set(item.id, (packsByItem.get(item.id) ?? 0) + b.quantity)
        }
      }

      // Items the supplier sent that weren't ordered: same invoice, no PO line.
      const codes: Array<string | null> = []
      if (extras.length > 0) {
        const ids = [...new Set(extras.map((e) => e.product_id))]
        const products = await db.select({
          id: product.id, name: product.name, strength: product.strength, units_per_pack: product.units_per_pack,
          pack_label: product.pack_label, gtin: product.gtin, barcode_raw: product.barcode_raw,
        }).from(product).where(inArray(product.id, ids))
        const pMap = new Map(products.map((p) => [p.id, p]))
        for (const e of extras) {
          const p = pMap.get(e.product_id)
          if (!p) throw new InvoiceError(400, "One of the extra items no longer exists")
          for (const b of e.batches) {
            invoiceLines.push({
              product_id: p.id, product_name: p.name, product_strength: p.strength,
              batch_number: b.batch_number, expiry_date: b.expiry_date, packs: b.quantity,
              units_per_pack: p.units_per_pack, pack_label: p.pack_label,
              pack_cost: b.bonus ? 0 : b.unit_cost ?? null,
            })
          }
        }
        codes.push(...products.flatMap((p) => [p.gtin, p.barcode_raw]))
      }

      const { invoice, batchIds } = await recordSupplierInvoice(db, ctx, {
        branchId: po.branch_id, supplierId: po.supplier_id,
        purchaseOrder: { id: po.id, po_number: po.po_number }, header, lines: invoiceLines,
      })

      for (const [itemId, packs] of packsByItem) {
        const item = itemMap.get(itemId)!
        await db.update(purchase_order_item)
          .set({ quantity_received: sql`${purchase_order_item.quantity_received} + ${packs}` })
          .where(eq(purchase_order_item.id, itemId))
        item.quantity_received += packs
        const [p] = await db.select({ gtin: product.gtin, raw: product.barcode_raw }).from(product).where(eq(product.id, item.product_id!)).limit(1)
        codes.push(p?.gtin ?? null, p?.raw ?? null)
      }

      const complete = close || items.every((i) => i.quantity_received >= i.quantity_ordered)
      await db.update(purchase_order).set({
        status: complete ? "received" : "partially_received",
        received_at: complete ? new Date() : null,
        sent_at: po.sent_at ?? new Date(),
        updated_at: new Date(),
      }).where(eq(purchase_order.id, id))

      await db.insert(audit_log).values({
        organization_id: ctx.organizationId, actor_id: ctx.userId, action: "purchase_order.receive",
        entity: "purchase_order", entity_id: id,
        diff: {
          po_number: po.po_number, invoice_id: invoice.id, invoice_number: invoice.invoice_number,
          batches: batchIds.length, closed: complete, lines: lines.map((l) => ({ item_id: l.item_id, batches: l.batches })),
          ...(extras.length ? { extras } : {}),
        },
      })
      const order = await loadPurchaseOrder(db, id, canSeeCost)
      return {
        status: 200,
        body: { order, batches: batchIds.length, complete, invoice: { id: invoice.id, invoice_number: invoice.invoice_number } },
        after: codes,
      }
    }))
    if (out.after) await invalidateBarcodeCache(ctx.organizationId, out.after)
    return NextResponse.json(out.body, { status: out.status })
  } catch (err) {
    if (err instanceof InvoiceError) return NextResponse.json(invoiceErrorBody(err), { status: err.status })
    throw err
  }
}
