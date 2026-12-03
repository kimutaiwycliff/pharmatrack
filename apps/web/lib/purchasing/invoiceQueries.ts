import { and, asc, desc, eq, gte, inArray, or, sql, type SQL } from "drizzle-orm"
import {
  audit_log, branch, product_batch, purchase_order, supplier_invoice, supplier_invoice_item, user, type DrizzleDB,
} from "@pharmatrack/db"

// Read side of supplier invoices (ADR-025). Money is hidden from staff who
// can't see cost.

export interface InvoiceListRow {
  id: string
  invoice_number: string | null
  invoice_date: string
  supplier_id: string | null
  supplier_name: string | null
  branch_name: string | null
  purchase_order_id: string | null
  po_number: string | null
  line_count: number
  uncosted_lines: number
  invoice_total: number | null
  lines_total: number | null
  /** invoice_total − lines_total when both are known and differ by a cent or more. */
  difference: number | null
  received_by_name: string | null
  received_at: string
}

export interface InvoiceListQuery {
  branchId: string | null
  supplierId?: string | null
  q?: string | null
  /** Nairobi calendar days on the invoice date, inclusive. */
  from?: string | null
  to?: string | null
  flagged?: boolean
  limit: number
  offset: number
}

const num = (v: string | null | undefined) => (v == null ? null : Number(v))

function difference(total: string | null, lines: string | null): number | null {
  if (total == null || lines == null) return null
  const d = Math.round(Number(total) * 100) - Math.round(Number(lines) * 100)
  return d === 0 ? null : d / 100
}

export async function listInvoices(db: DrizzleDB, q: InvoiceListQuery, canSeeCost: boolean) {
  const where: SQL[] = []
  if (q.branchId) where.push(eq(supplier_invoice.branch_id, q.branchId))
  if (q.supplierId) where.push(eq(supplier_invoice.supplier_id, q.supplierId))
  if (q.from) where.push(gte(supplier_invoice.invoice_date, q.from))
  if (q.to) where.push(sql`${supplier_invoice.invoice_date} <= ${q.to}`)
  if (q.q) {
    const like = `%${q.q.replace(/[\\%_]/g, (c) => `\\${c}`)}%`
    where.push(or(
      sql`${supplier_invoice.invoice_number} ilike ${like}`,
      sql`${supplier_invoice.supplier_name} ilike ${like}`,
      sql`${purchase_order.po_number} ilike ${like}`,
    )!)
  }
  if (q.flagged) {
    where.push(or(
      sql`${supplier_invoice.invoice_number} is null`,
      sql`${supplier_invoice.invoice_total} is distinct from ${supplier_invoice.lines_total}
          and ${supplier_invoice.invoice_total} is not null and ${supplier_invoice.lines_total} is not null`,
    )!)
  }

  const rows = await db.select({
    inv: supplier_invoice, branch_name: branch.name, po_number: purchase_order.po_number, received_by_name: user.name,
    total: sql<number>`count(*) over ()`.mapWith(Number),
  }).from(supplier_invoice)
    .leftJoin(branch, eq(branch.id, supplier_invoice.branch_id))
    .leftJoin(purchase_order, eq(purchase_order.id, supplier_invoice.purchase_order_id))
    .leftJoin(user, eq(user.id, supplier_invoice.received_by))
    .where(where.length ? and(...where) : undefined)
    .orderBy(desc(supplier_invoice.received_at))
    .limit(q.limit).offset(q.offset)

  const invoices: InvoiceListRow[] = rows.map(({ inv, branch_name, po_number, received_by_name }) => ({
    id: inv.id,
    invoice_number: inv.invoice_number,
    invoice_date: inv.invoice_date,
    supplier_id: inv.supplier_id,
    supplier_name: inv.supplier_name,
    branch_name,
    purchase_order_id: inv.purchase_order_id,
    po_number,
    line_count: inv.line_count,
    uncosted_lines: inv.uncosted_lines,
    invoice_total: canSeeCost ? num(inv.invoice_total) : null,
    lines_total: canSeeCost ? num(inv.lines_total) : null,
    difference: canSeeCost ? difference(inv.invoice_total, inv.lines_total) : null,
    received_by_name,
    received_at: inv.received_at.toISOString(),
  }))
  return { invoices, total: rows[0]?.total ?? 0 }
}

export interface InvoiceItemTrace {
  id: string
  product_id: string | null
  product_name: string
  product_strength: string | null
  batch_id: string | null
  batch_number: string
  expiry_date: string
  pack_label: string | null
  units_per_pack: number
  packs: number
  quantity: number
  pack_cost: number | null
  line_total: number | null
  po_line: boolean
  /** Where this batch's units went since it arrived (stock ledger). */
  sold: number
  adjusted: number
  /** Units left in the batch now; null when the batch was deleted. */
  remaining: number | null
}

export interface InvoiceTrailEntry {
  at: string
  action: string
  actor_name: string | null
  diff: unknown
}

export interface InvoiceDetail extends InvoiceListRow {
  notes: string | null
  branch_id: string
  items: InvoiceItemTrace[]
  trail: InvoiceTrailEntry[]
}

export async function loadInvoice(db: DrizzleDB, id: string, canSeeCost: boolean): Promise<InvoiceDetail | null> {
  const [row] = await db.select({
    inv: supplier_invoice, branch_name: branch.name, po_number: purchase_order.po_number, received_by_name: user.name,
  }).from(supplier_invoice)
    .leftJoin(branch, eq(branch.id, supplier_invoice.branch_id))
    .leftJoin(purchase_order, eq(purchase_order.id, supplier_invoice.purchase_order_id))
    .leftJoin(user, eq(user.id, supplier_invoice.received_by))
    .where(eq(supplier_invoice.id, id)).limit(1)
  if (!row) return null
  const { inv } = row

  const items = await db.select().from(supplier_invoice_item)
    .where(eq(supplier_invoice_item.invoice_id, id)).orderBy(asc(supplier_invoice_item.sort_order))
  const batchIds = items.map((i) => i.batch_id).filter((b): b is string => !!b)

  const batches = batchIds.length
    ? await db.select({ id: product_batch.id, q: product_batch.quantity_remaining }).from(product_batch).where(inArray(product_batch.id, batchIds))
    : []
  const remaining = new Map(batches.map((b) => [b.id, b.q]))
  // What happened to each batch after it arrived, from the stock ledger.
  const moved = batchIds.length
    ? ((await db.execute(sql`
        select batch_id,
               coalesce(-sum(quantity_delta) filter (where kind = 'sale'), 0)::int as sold,
               coalesce(sum(quantity_delta) filter (where kind not in ('sale', 'receive')), 0)::int as adjusted
        from stock_movement
        where batch_id in (${sql.join(batchIds.map((b) => sql`${b}`), sql`, `)})
          and not (kind = 'receive' and source_type = 'supplier_invoice' and source_id = ${id})
        group by batch_id`)) as unknown as Array<{ batch_id: string; sold: number; adjusted: number }>)
    : []
  const movedMap = new Map(moved.map((m) => [m.batch_id, m]))

  const audits = await db.select({ at: audit_log.created_at, action: audit_log.action, diff: audit_log.diff, actor_name: user.name })
    .from(audit_log).leftJoin(user, eq(user.id, audit_log.actor_id))
    .where(and(eq(audit_log.entity, "supplier_invoice"), eq(audit_log.entity_id, id)))
    .orderBy(asc(audit_log.created_at))
  const batchAudits = batchIds.length
    ? await db.select({ at: audit_log.created_at, action: audit_log.action, diff: audit_log.diff, actor_name: user.name })
        .from(audit_log).leftJoin(user, eq(user.id, audit_log.actor_id))
        .where(and(eq(audit_log.entity, "product_batch"), inArray(audit_log.entity_id, batchIds)))
        .orderBy(asc(audit_log.created_at))
    : []

  const scrub = (diff: unknown) => {
    if (canSeeCost || !diff || typeof diff !== "object") return diff
    const d = { ...(diff as Record<string, unknown>) }
    delete d.invoice_total; delete d.lines_total
    if (d.changes && typeof d.changes === "object") {
      const c = { ...(d.changes as Record<string, unknown>) }
      delete c.invoice_total; delete c.cost_price
      d.changes = c
    }
    return d
  }

  return {
    id: inv.id,
    invoice_number: inv.invoice_number,
    invoice_date: inv.invoice_date,
    supplier_id: inv.supplier_id,
    supplier_name: inv.supplier_name,
    branch_id: inv.branch_id,
    branch_name: row.branch_name,
    purchase_order_id: inv.purchase_order_id,
    po_number: row.po_number,
    line_count: inv.line_count,
    uncosted_lines: inv.uncosted_lines,
    invoice_total: canSeeCost ? num(inv.invoice_total) : null,
    lines_total: canSeeCost ? num(inv.lines_total) : null,
    difference: canSeeCost ? difference(inv.invoice_total, inv.lines_total) : null,
    received_by_name: row.received_by_name,
    received_at: inv.received_at.toISOString(),
    notes: inv.notes,
    items: items.map((i) => {
      const m = i.batch_id ? movedMap.get(i.batch_id) : undefined
      return {
        id: i.id,
        product_id: i.product_id,
        product_name: i.product_name,
        product_strength: i.product_strength,
        batch_id: i.batch_id,
        batch_number: i.batch_number,
        expiry_date: i.expiry_date,
        pack_label: i.pack_label,
        units_per_pack: i.units_per_pack,
        packs: i.packs,
        quantity: i.quantity,
        pack_cost: canSeeCost ? num(i.pack_cost) : null,
        line_total: canSeeCost ? num(i.line_total) : null,
        po_line: !!i.purchase_order_item_id,
        sold: m?.sold ?? 0,
        adjusted: m?.adjusted ?? 0,
        remaining: i.batch_id ? remaining.get(i.batch_id) ?? null : null,
      }
    }),
    trail: [...audits, ...batchAudits]
      .sort((a, b) => a.at.getTime() - b.at.getTime())
      .map((a) => ({ at: a.at.toISOString(), action: a.action, actor_name: a.actor_name, diff: scrub(a.diff) })),
  }
}

/** Invoices received against one purchase order, oldest first. */
export async function invoicesForOrder(db: DrizzleDB, purchaseOrderId: string, canSeeCost: boolean) {
  const rows = await db.select({
    id: supplier_invoice.id, invoice_number: supplier_invoice.invoice_number, invoice_date: supplier_invoice.invoice_date,
    invoice_total: supplier_invoice.invoice_total, lines_total: supplier_invoice.lines_total,
    line_count: supplier_invoice.line_count, received_at: supplier_invoice.received_at, received_by_name: user.name,
  }).from(supplier_invoice).leftJoin(user, eq(user.id, supplier_invoice.received_by))
    .where(eq(supplier_invoice.purchase_order_id, purchaseOrderId))
    .orderBy(asc(supplier_invoice.received_at))
  return rows.map((r) => ({
    ...r,
    invoice_total: canSeeCost ? num(r.invoice_total) : null,
    lines_total: canSeeCost ? num(r.lines_total) : null,
    difference: canSeeCost ? difference(r.invoice_total, r.lines_total) : null,
    received_at: r.received_at.toISOString(),
  }))
}
