import { z } from "zod"
import { and, eq, isNull, sql } from "drizzle-orm"
import {
  audit_log, product_batch, supplier, supplier_invoice, supplier_invoice_item, type DrizzleDB,
} from "@pharmatrack/db"
import { tagStockChange } from "@/lib/stock/ledger"

// Supplier invoices (ADR-025): every delivery is recorded as one invoice whose
// lines are the batches that went into stock.

const day = z.string().regex(/^\d{4}-\d{2}-\d{2}$/, "Use YYYY-MM-DD")

export const nairobiToday = () => new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Nairobi" }).format(new Date())

/** The invoice details staff type from the paper invoice. */
export const invoiceHeaderSchema = z.object({
  invoice_number: z.string().trim().min(1).max(80).nullish(),
  invoice_date: day,
  /** The total printed on the invoice (KES). Optional: compared with the lines. */
  invoice_total: z.number().nonnegative().max(1_000_000_000).nullish(),
  notes: z.string().trim().max(500).nullish(),
  /** Staff confirmed this really is a second invoice with the same number. */
  confirm_duplicate: z.boolean().optional(),
})
export type InvoiceHeader = z.infer<typeof invoiceHeaderSchema>

export interface InvoiceLine {
  product_id: string
  product_name: string
  product_strength: string | null
  batch_number: string
  expiry_date: string
  /** Packs as counted off the invoice. */
  packs: number
  units_per_pack: number
  pack_label: string | null
  /** Cost per pack on the invoice; null = not entered. */
  pack_cost: number | null
  purchase_order_item_id?: string | null
}

export class InvoiceError extends Error {
  constructor(public status: number, message: string, public code?: string, public details?: Record<string, unknown>) {
    super(message)
  }
}

/** Android app versions from before invoice numbers existed can't send one. */
export function isLegacyAndroid(request: Request): boolean {
  return request.headers.get("x-pt-platform") === "android"
}

/** The web app must give an invoice number; older Android apps may not. */
export function requireInvoiceNumber(header: InvoiceHeader, request: Request): void {
  if (!header.invoice_number && !isLegacyAndroid(request)) {
    throw new InvoiceError(400, "Enter the supplier's invoice number", "invoice_number_required")
  }
  if (header.invoice_date > nairobiToday()) {
    throw new InvoiceError(400, "The invoice date can't be in the future", "invoice_date_future")
  }
}

/** An earlier invoice from the same supplier with the same number, if any. */
export async function findDuplicateInvoice(db: DrizzleDB, supplierId: string | null, invoiceNumber: string) {
  const [dupe] = await db.select({
    id: supplier_invoice.id, invoice_number: supplier_invoice.invoice_number,
    invoice_date: supplier_invoice.invoice_date, received_at: supplier_invoice.received_at,
  }).from(supplier_invoice).where(and(
    sql`lower(btrim(${supplier_invoice.invoice_number})) = lower(btrim(${invoiceNumber}))`,
    supplierId ? eq(supplier_invoice.supplier_id, supplierId) : isNull(supplier_invoice.supplier_id),
  )).limit(1)
  return dupe ?? null
}

/** Whole cents, never floats, for money (CLAUDE.md §2.4). */
const cents = (kes: number) => Math.round(kes * 100)
const kes = (c: number) => (c / 100).toFixed(2)

/**
 * Record one delivery inside the caller's withTenant transaction:
 * - an invoice header;
 * - one product_batch per line, quantity in base units and cost per base unit;
 * - an invoice line pointing at each batch;
 * - an audit row.
 * The stock ledger rows are tagged with the invoice. Throws InvoiceError (409
 * "duplicate_invoice") when the supplier already has an invoice with this
 * number, unless the caller confirmed it.
 */
export async function recordSupplierInvoice(db: DrizzleDB, ctx: { organizationId: string; userId: string }, args: {
  branchId: string
  supplierId: string | null
  purchaseOrder?: { id: string; po_number: string } | null
  header: InvoiceHeader
  lines: InvoiceLine[]
}) {
  const { header, lines } = args
  if (lines.length === 0) throw new InvoiceError(400, "Add at least one item")
  const today = nairobiToday()
  for (const l of lines) {
    if (l.expiry_date <= today) throw new InvoiceError(400, `${l.product_name}: batch ${l.batch_number} is already expired`)
  }

  const number = header.invoice_number?.trim() || null
  if (number && !header.confirm_duplicate) {
    const dupe = await findDuplicateInvoice(db, args.supplierId, number)
    if (dupe) {
      throw new InvoiceError(409, `Invoice ${dupe.invoice_number} from this supplier was already received`, "duplicate_invoice", {
        existing: { id: dupe.id, invoice_number: dupe.invoice_number, invoice_date: dupe.invoice_date, received_at: dupe.received_at },
      })
    }
  }

  const supplierName = args.supplierId
    ? (await db.select({ name: supplier.name }).from(supplier).where(eq(supplier.id, args.supplierId)).limit(1))[0]?.name ?? null
    : null

  const costed = lines.filter((l) => l.pack_cost != null)
  const linesTotalCents = costed.reduce((s, l) => s + cents(l.pack_cost!) * l.packs, 0)

  const [invoice] = await db.insert(supplier_invoice).values({
    organization_id: ctx.organizationId,
    branch_id: args.branchId,
    supplier_id: args.supplierId,
    supplier_name: supplierName,
    purchase_order_id: args.purchaseOrder?.id ?? null,
    invoice_number: number,
    invoice_date: header.invoice_date,
    invoice_total: header.invoice_total == null ? null : kes(cents(header.invoice_total)),
    lines_total: costed.length ? kes(linesTotalCents) : null,
    line_count: lines.length,
    uncosted_lines: lines.length - costed.length,
    notes: header.notes?.trim() || null,
    received_by: ctx.userId,
  }).returning()

  await tagStockChange(db, {
    kind: "receive", sourceType: "supplier_invoice", sourceId: invoice!.id,
    ref: number ?? args.purchaseOrder?.po_number ?? "No invoice number",
    actorId: ctx.userId,
    note: [supplierName, args.purchaseOrder ? `against ${args.purchaseOrder.po_number}` : null].filter(Boolean).join(" · ") || null,
  })

  const batchIds: string[] = []
  for (let i = 0; i < lines.length; i++) {
    const l = lines[i]!
    const upp = Math.max(1, l.units_per_pack)
    const quantity = l.packs * upp
    const [b] = await db.insert(product_batch).values({
      organization_id: ctx.organizationId,
      product_id: l.product_id,
      branch_id: args.branchId,
      supplier_id: args.supplierId,
      batch_number: l.batch_number,
      expiry_date: l.expiry_date,
      quantity_received: quantity,
      quantity_remaining: quantity,
      // Batch cost is per BASE UNIT (reports multiply by units sold).
      cost_price: l.pack_cost == null ? null : (Math.round(cents(l.pack_cost) / upp) / 100).toFixed(2),
      received_by: ctx.userId,
      purchase_order_item_id: l.purchase_order_item_id ?? null,
      supplier_invoice_id: invoice!.id,
    }).returning({ id: product_batch.id })
    batchIds.push(b!.id)
    await db.insert(supplier_invoice_item).values({
      organization_id: ctx.organizationId,
      invoice_id: invoice!.id,
      product_id: l.product_id,
      product_name: l.product_name,
      product_strength: l.product_strength,
      batch_id: b!.id,
      batch_number: l.batch_number,
      expiry_date: l.expiry_date,
      purchase_order_item_id: l.purchase_order_item_id ?? null,
      pack_label: l.pack_label,
      units_per_pack: upp,
      packs: l.packs,
      quantity,
      pack_cost: l.pack_cost == null ? null : kes(cents(l.pack_cost)),
      line_total: l.pack_cost == null ? null : kes(cents(l.pack_cost) * l.packs),
      sort_order: i,
    })
  }

  await db.insert(audit_log).values({
    organization_id: ctx.organizationId, actor_id: ctx.userId, action: "supplier_invoice.receive",
    entity: "supplier_invoice", entity_id: invoice!.id,
    diff: {
      invoice_number: number, invoice_date: header.invoice_date, supplier: supplierName,
      purchase_order: args.purchaseOrder?.po_number ?? null, lines: lines.length,
      invoice_total: invoice!.invoice_total, lines_total: invoice!.lines_total,
      duplicate_confirmed: header.confirm_duplicate === true ? true : undefined,
    },
  })

  return { invoice: invoice!, batchIds }
}

/** Turn an InvoiceError into the JSON response the UI expects. */
export function invoiceErrorBody(err: InvoiceError) {
  return { error: err.message, ...(err.code ? { code: err.code } : {}), ...(err.details ?? {}) }
}
