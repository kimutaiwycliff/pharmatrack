import { NextResponse } from "next/server"
import { z } from "zod"
import { and, eq, gt, gte, asc, inArray, isNull, sql } from "drizzle-orm"
import {
  product, product_batch, product_pack_size, sale, sale_item, payment, mpesa_stk_request, controlled_substance_log, organization, org_settings, type DrizzleDB,
} from "@pharmatrack/db"
import { nairobiYYMMDD } from "@pharmatrack/core/sync"
import { normalizeKePhone } from "@pharmatrack/core"
import { stkCoversSale } from "@/lib/mpesa/stk"
import { saleTimestamp } from "@/lib/sales/sold-at"
import { reservedByOrders } from "@/lib/sync/allocation"
import { zUuid } from "@/lib/api/validation"
import { tagStockChange } from "@/lib/stock/ledger"
import { CreditNotAllowedError, InvalidCreditCustomerError, creditCustomerProblem, recordCreditSale } from "@/lib/credit/ledger"

// Recording a sale: price guard, stock guard, FEFO decrement, controlled
// register, M-Pesa claim and payment rows, in the caller's tenant transaction.
// POST /api/sales is a thin wrapper around it; the cashier station (ADR-021)
// collects paid orders through the same function.

interface Shortfall { product_id: string; product_name: string; requested: number; available: number }
// Thrown to roll back the sale transaction when stock is insufficient.
export class InsufficientStockError extends Error {
  constructor(public shortfalls: Shortfall[]) { super("Insufficient stock") }
}

// Thrown when a submitted product_id doesn't resolve to a real, org-scoped
// product — either a stale/bad client payload, or a tampered request
// referencing a product that doesn't belong to this tenant.
export class InvalidProductError extends Error {
  constructor(public productId: string, public productName: string) { super("Invalid product") }
}

// A product (or pack) with no selling price yet — e.g. added by Quick Start
// from a catalogue item that had no reference price. Never sold for free.
export class UnpricedProductError extends Error {
  constructor(public productName: string) { super("Unpriced product") }
}

// The sale names an M-Pesa STK payment that isn't confirmed, is already on
// another sale, or doesn't cover the M-Pesa part (migration 045).
export class MpesaNotConfirmedError extends Error {}

const cartItemSchema = z.object({
  product_id: zUuid(),
  product_name: z.string(),
  product_strength: z.string().nullable(),
  quantity: z.number().int().positive(),
  unit_price: z.number().nonnegative(),
  discount_percent: z.number().min(0).max(100).default(0),
  line_total: z.number().nonnegative(),
  base_unit: z.string(),
  is_controlled: z.boolean(),
  // Selling in a pack size (e.g. a strip of 10) instead of the base unit.
  // `quantity` is still in BASE units (what FEFO deducts); the pack size only
  // changes the price, which the server re-reads from product_pack_size.
  sell_unit: z.object({
    pack_size_id: zUuid(),
    unit_count: z.number().int().positive(),
  }).nullable().optional(),
})

export const saleSchema = z.object({
  branch_id: zUuid(),
  shift_id: zUuid().nullable(),
  items: z.array(cartItemSchema).min(1),
  discount_amount: z.number().nonnegative().default(0),
  // credit: the customer pays later (ADR-026); needs customer_name + a valid phone.
  payment_method: z.enum(["cash", "mpesa", "card", "split", "credit"]),
  // Card only: the terminal's approval code / last 4 (optional, manual confirm).
  card_reference: z.string().trim().max(40).nullable().optional(),
  amount_tendered: z.number().nonnegative().nullable(),
  change_given: z.number().nonnegative().nullable(),
  mpesa_reference: z.string().nullable(),
  // The STK push this sale was paid with: checked server-side (paid, unused,
  // covers the M-Pesa part) and tied to the sale, so it can't pay twice.
  mpesa_checkout_request_id: z.string().min(1).max(100).nullable().optional(),
  // Only meaningful when payment_method === "split" - the cash/M-Pesa
  // breakdown, needed to record real per-method payment rows so shift
  // variance (which only counts actual cash) isn't blind to split sales.
  cash_amount: z.number().nonnegative().nullable().optional(),
  mpesa_amount: z.number().nonnegative().nullable().optional(),
  customer_name: z.string().nullable(),
  customer_phone: z.string().nullable(),
  // Idempotency key for offline sales — the server dedupes on it so a re-synced
  // sale never creates a duplicate.
  offline_reference: z.string().nullable().optional(),
  // When a queued offline sale actually happened. Only honoured together with
  // offline_reference, never in the future and at most 30 days back —
  // otherwise the sale is dated when it reaches the server.
  sold_at: z.string().datetime({ offset: true }).optional(),
})
export type SaleInput = z.infer<typeof saleSchema>

/** What createSale records: a till sale or a cashier-station collect (ADR-021). */
export type SaleData = SaleInput

/** A price fixed when an order was sent: per line, in item order. */
export interface LockedPricing {
  lines: Array<{ unitPrice: number; discountPercent: number }>
  discountAmount: number
}

export interface SaleOptions {
  /** Charge these prices instead of re-pricing (an order collected after a price edit). */
  locked?: LockedPricing
  /** The order being collected: its own stock hold is what this sale consumes. */
  counterOrderId?: string
  /** Who served at the order desk (cashier_id is who took the money). */
  soldBy?: string | null
}

export interface SaleActor {
  organizationId: string
  userId: string
  /** Holder of `pos.discount`. Without it any submitted discount is clamped to zero. */
  mayDiscount: boolean
  /** Holder of `pos.credit` (ADR-026). Without it a credit sale is refused. */
  mayCredit?: boolean
}

function receiptNumber(seq: number, at: Date): string {
  // Nairobi calendar day, whatever timezone the server runs in.
  return `RCP-${nairobiYYMMDD(at.getTime())}-${String(seq).padStart(6, "0")}`
}

/** Server-side price of a cart: each line from the product's current price
 *  (or pack price), discounts clamped to what's allowed — or, with `locked`,
 *  the prices fixed when an order was sent. Throws InvalidProductError /
 *  UnpricedProductError. Shared by sales and cashier-station orders. */
export async function priceCart(
  db: DrizzleDB,
  items: SaleInput["items"],
  discountRequested: number,
  mayDiscount: boolean,
  locked?: LockedPricing,
) {
  const productIds = [...new Set(items.map((i) => i.product_id))]

  // ── Price guard: the server is the source of truth for money, never the
  // client — a request payload (mobile or web) is just as easy to tamper
  // with as any other client input, so unit_price/discount_percent/line_total
  // submitted by the caller are never trusted for the actual charge. Each
  // line is recomputed here from the product's current selling_price and
  // max_discount_percent (client's discount is only ever clamped down, never
  // trusted upward) before anything is persisted.
  const priceRows = await db.select({
    id: product.id, selling_price: product.selling_price, max_discount_percent: product.max_discount_percent,
    cost_price: product.cost_price,
  }).from(product).where(inArray(product.id, productIds))
  const priceMap = new Map(priceRows.map((p) => [p.id, {
    sellingPrice: Number(p.selling_price),
    maxDiscount: p.max_discount_percent != null ? Number(p.max_discount_percent) : 100,
    costPrice: p.cost_price,
  }]))

  const packIds = items.map((i) => i.sell_unit?.pack_size_id).filter((id): id is string => !!id)
  const packRows = packIds.length > 0
    ? await db.select({
        id: product_pack_size.id, product_id: product_pack_size.product_id, unit_count: product_pack_size.unit_count,
        selling_price: product_pack_size.selling_price, is_active: product_pack_size.is_active,
      }).from(product_pack_size).where(inArray(product_pack_size.id, packIds))
    : []
  const packMap = new Map(packRows.map((p) => [p.id, p]))

  const itemPricing = items.map((item, idx) => {
    const priced = priceMap.get(item.product_id)
    if (!priced) throw new InvalidProductError(item.product_id, item.product_name)
    const fixed = locked?.lines[idx]
    if (fixed) {
      const lineTotal = Number((item.quantity * fixed.unitPrice * (1 - fixed.discountPercent / 100)).toFixed(2))
      return { unitPrice: fixed.unitPrice, discountPercent: fixed.discountPercent, lineTotal }
    }
    let unitPrice = priced.sellingPrice
    if (item.sell_unit) {
      const pack = packMap.get(item.sell_unit.pack_size_id)
      // The pack must belong to this product, be on sale, still contain the
      // same number of units, and the quantity must be whole packs.
      if (!pack || pack.product_id !== item.product_id || !pack.is_active ||
          pack.unit_count !== item.sell_unit.unit_count || item.quantity % pack.unit_count !== 0) {
        throw new InvalidProductError(item.product_id, item.product_name)
      }
      // Effective price per base unit, so FEFO-split lines still sum to
      // packs × pack price.
      unitPrice = Number(pack.selling_price) / pack.unit_count
    }
    if (!(unitPrice > 0)) throw new UnpricedProductError(item.product_name)
    const discountPercent = mayDiscount ? Math.min(item.discount_percent, priced.maxDiscount) : 0
    const lineTotal = Number((item.quantity * unitPrice * (1 - discountPercent / 100)).toFixed(2))
    return { unitPrice, discountPercent, lineTotal }
  })

  const subtotal = Number(itemPricing.reduce((s, p) => s + p.lineTotal, 0).toFixed(2))

  // ── Discount guard: mirrors CartPanel.tsx's maxAllowedDiscount UI warning,
  // except enforced here — that banner is cosmetic only ("manager approval
  // required") and nothing previously stopped a tampered request from
  // submitting any discount_amount at all. Capped by the most restrictive
  // max_discount_percent across the cart's actual products (server-fetched
  // priceMap, not client-claimed), same rule the UI computes for display.
  const discountCapPercent = Math.min(...items.map((item) => priceMap.get(item.product_id)!.maxDiscount))
  const maxDiscountAmount = (subtotal * discountCapPercent) / 100
  const discountAmount = locked
    ? Math.min(locked.discountAmount, subtotal)
    : mayDiscount ? Math.min(discountRequested, maxDiscountAmount) : 0
  const totalAmount = Math.max(0, Number((subtotal - discountAmount).toFixed(2)))

  return { priceMap, itemPricing, subtotal, discountAmount, totalAmount }
}

/** Stock guard: never sell (or hold) more than is on hand for the branch,
 *  less what other open cashier-station orders hold. Tills share one pool
 *  (ADR-023): another till's allowance is not a hold. Takes the branch's
 *  allocation lock for the rest of the transaction, so sales, order sends and
 *  device top-ups can't race. Throws InsufficientStockError. */
export async function assertStock(db: DrizzleDB, branchId: string, items: Array<{ product_id: string; product_name: string; quantity: number }>, excludeOrderId?: string) {
  const productIds = [...new Set(items.map((i) => i.product_id))]
  // Lock first, then read: a sale or send waiting here must see the stock and
  // holds left by the one ahead of it, not a figure read before it committed.
  await db.execute(sql`select pg_advisory_xact_lock(hashtext(${"alloc:" + branchId}))`)
  const availRows = await db.select({
    pid: product_batch.product_id,
    avail: sql<number>`coalesce(sum(${product_batch.quantity_remaining}), 0)::int`,
  }).from(product_batch)
    .where(and(eq(product_batch.branch_id, branchId), inArray(product_batch.product_id, productIds), gt(product_batch.quantity_remaining, 0)))
    .groupBy(product_batch.product_id)
  // Stock held by cashier-station orders (ADR-021) isn't ours to sell,
  // except the order this sale is collecting. Tills' allowances are NOT
  // subtracted: every till sells from the same pool (ADR-023).
  const held = await reservedByOrders(db, branchId, productIds, excludeOrderId)
  const availMap = new Map(availRows.map((r) => [r.pid, Math.max(0, Number(r.avail) - (held.get(r.pid) ?? 0))]))

  const requested = new Map<string, number>()
  for (const i of items) requested.set(i.product_id, (requested.get(i.product_id) ?? 0) + i.quantity)

  const shortfalls: Shortfall[] = []
  for (const [pid, qty] of requested) {
    const avail = availMap.get(pid) ?? 0
    if (qty > avail) {
      shortfalls.push({ product_id: pid, product_name: items.find((i) => i.product_id === pid)?.product_name ?? "Item", requested: qty, available: avail })
    }
  }
  if (shortfalls.length > 0) throw new InsufficientStockError(shortfalls)
}

/** Record one sale inside the caller's `withTenant` transaction. Throws the
 *  errors above (mapped to responses by `saleErrorResponse`), which roll the
 *  whole transaction back. */
export async function createSale(db: DrizzleDB, actor: SaleActor, data: SaleData, options: SaleOptions = {}) {
  const { mayDiscount } = actor
  // ── Idempotency: a re-synced offline sale must not duplicate ──────────────
  if (data.offline_reference) {
    const [dupe] = await db.select().from(sale).where(eq(sale.offline_reference, data.offline_reference)).limit(1)
    if (dupe) return { sale: dupe, items: [], deduped: true }
  }

  const credit = data.payment_method === "credit"
  if (credit) {
    if (!actor.mayCredit) throw new CreditNotAllowedError()
    const problem = creditCustomerProblem(data.customer_name, data.customer_phone)
    if (problem) throw new InvalidCreditCustomerError(problem)
  }

  const { priceMap, itemPricing, subtotal, discountAmount, totalAmount } =
    await priceCart(db, data.items, data.discount_amount, mayDiscount, options.locked)

  await assertStock(db, data.branch_id, data.items, options.counterOrderId)

  const seqRows = (await db.execute(sql`select nextval('receipt_number_seq')::int as n`)) as unknown as Array<{ n: number }>
  const soldAt = saleTimestamp(data.offline_reference, data.sold_at)
  const receipt = receiptNumber(seqRows[0]!.n, soldAt)

  const [saleRow] = await db.insert(sale).values({
    organization_id: actor.organizationId,
    branch_id: data.branch_id,
    shift_id: data.shift_id,
    cashier_id: actor.userId,
    receipt_number: receipt,
    status: "completed",
    subtotal: String(subtotal),
    discount_amount: String(discountAmount),
    tax_amount: "0",
    total_amount: String(totalAmount),
    payment_method: data.payment_method,
    offline_reference: data.offline_reference ?? null,
    amount_tendered: credit ? "0" : data.amount_tendered != null ? String(data.amount_tendered) : null,
    change_given: credit ? "0" : data.change_given != null ? String(data.change_given) : null,
    customer_name: credit ? data.customer_name!.trim() : data.customer_name,
    customer_phone: credit ? normalizeKePhone(data.customer_phone) : data.customer_phone,
    created_at: soldAt,
    counter_order_id: options.counterOrderId ?? null,
    sold_by: options.soldBy ?? null,
  }).returning()

  // Every batch decrement below lands in the stock ledger as this sale.
  await tagStockChange(db, {
    kind: "sale", sourceType: "sale", sourceId: saleRow!.id, ref: receipt, actorId: actor.userId,
    note: options.counterOrderId ? "Collected at the cashier station" : null,
  })

  // Build sale_item rows with FEFO batch deduction. `meta` runs parallel to the
  // insert array so we can attach controlled-substance logs to the right line.
  const rows: Array<typeof sale_item.$inferInsert> = []
  const meta: Array<{ controlled: boolean; batch_number: string | null }> = []

  for (let idx = 0; idx < data.items.length; idx++) {
    const item = data.items[idx]!
    const priced = itemPricing[idx]!
    const batches = await db.select({
      id: product_batch.id, quantity_remaining: product_batch.quantity_remaining, batch_number: product_batch.batch_number,
      cost_price: product_batch.cost_price,
    }).from(product_batch)
      .where(and(eq(product_batch.product_id, item.product_id), eq(product_batch.branch_id, data.branch_id), gt(product_batch.quantity_remaining, 0)))
      .orderBy(asc(product_batch.expiry_date))

    let remaining = item.quantity
    for (const batch of batches) {
      if (remaining <= 0) break
      const take = Math.min(remaining, batch.quantity_remaining)
      // Atomic decrement that only succeeds if the stock is still there. The
      // old version guarded on the exact previous quantity but never checked
      // whether the UPDATE matched — a concurrent sale made it a silent no-op
      // and the line was recorded anyway (oversold). Now a lost race simply
      // skips this batch; the shortfall check below rejects if nothing's left.
      const [dec] = await db.update(product_batch)
        .set({ quantity_remaining: sql`${product_batch.quantity_remaining} - ${take}` })
        .where(and(eq(product_batch.id, batch.id), gte(product_batch.quantity_remaining, take)))
        .returning({ id: product_batch.id })
      if (!dec) continue
      rows.push({
        sale_id: saleRow!.id, product_id: item.product_id, batch_id: batch.id,
        product_name: item.product_name, quantity: take, unit_price: priced.unitPrice.toFixed(2),
        discount_percent: String(priced.discountPercent),
        line_total: String(Number((take * priced.unitPrice * (1 - priced.discountPercent / 100)).toFixed(2))),
        base_unit: item.base_unit, product_strength: item.product_strength,
        unit_cost: batch.cost_price ?? priceMap.get(item.product_id)?.costPrice ?? null,
      })
      meta.push({ controlled: item.is_controlled, batch_number: batch.batch_number })
      remaining -= take
    }

    // Pre-checked above, but a concurrent sale may have depleted a batch
    // between the check and our optimistic decrement — reject rather than
    // record an unbacked (oversold) line.
    if (remaining > 0) {
      throw new InsufficientStockError([{
        product_id: item.product_id, product_name: item.product_name,
        requested: item.quantity, available: item.quantity - remaining,
      }])
    }
  }

  const inserted = await db.insert(sale_item).values(rows).returning()

  // Controlled-substance register: one entry per dispensed batch line.
  const csRows = inserted
    .map((row, idx) => ({ row, m: meta[idx]! }))
    .filter(({ m }) => m.controlled && m.batch_number)
    .map(({ row, m }) => ({
      organization_id: actor.organizationId, sale_item_id: row.id,
      quantity: row.quantity, batch_number: m.batch_number,
    }))
  if (csRows.length > 0) await db.insert(controlled_substance_log).values(csRows)

  // A confirmed STK push: claim it for this sale (atomically — a payment
  // can only back one sale) and take its M-Pesa receipt number.
  let stk: { checkout_request_id: string; mpesa_receipt: string | null } | null = null
  if (data.mpesa_checkout_request_id && (data.payment_method === "mpesa" || data.payment_method === "split")) {
    const due = data.payment_method === "split"
      ? (data.mpesa_amount ?? Math.max(0, totalAmount - (data.cash_amount ?? 0)))
      : totalAmount
    const [claimed] = await db.update(mpesa_stk_request)
      .set({ sale_id: saleRow!.id, updated_at: new Date() })
      .where(and(
        eq(mpesa_stk_request.checkout_request_id, data.mpesa_checkout_request_id),
        eq(mpesa_stk_request.organization_id, actor.organizationId),
        eq(mpesa_stk_request.status, "paid"),
        isNull(mpesa_stk_request.sale_id),
        sql`${mpesa_stk_request.amount} + 0.001 >= ${due}`,
      ))
      .returning({ checkout_request_id: mpesa_stk_request.checkout_request_id, mpesa_receipt: mpesa_stk_request.mpesa_receipt })
    if (!claimed) {
      const [req] = await db.select().from(mpesa_stk_request)
        .where(and(eq(mpesa_stk_request.checkout_request_id, data.mpesa_checkout_request_id), eq(mpesa_stk_request.organization_id, actor.organizationId)))
        .limit(1)
      const check = req ? stkCoversSale({ status: req.status, sale_id: req.sale_id, amount: Number(req.amount) }, due) : null
      throw new MpesaNotConfirmedError(check && !check.ok ? check.reason : "That M-Pesa payment wasn't found.")
    }
    stk = claimed
  }
  const mpesaRef = stk?.mpesa_receipt ?? data.mpesa_reference

  // Payment detail (cash/mpesa/split). A split sale gets one row per
  // method it actually used, so shift variance (which sums payment.amount
  // where method='cash') sees the real cash collected instead of treating
  // the whole split total as non-cash.
  if (data.payment_method === "split") {
    const cashAmt = data.cash_amount ?? 0
    const mpesaAmt = data.mpesa_amount ?? Math.max(0, totalAmount - cashAmt)
    const rows = []
    if (cashAmt > 0) rows.push({ sale_id: saleRow!.id, method: "cash", amount: String(cashAmt) })
    if (mpesaAmt > 0) rows.push({ sale_id: saleRow!.id, method: "mpesa", amount: String(mpesaAmt), mpesa_receipt: mpesaRef, mpesa_checkout_id: stk?.checkout_request_id ?? null })
    if (rows.length > 0) await db.insert(payment).values(rows)
  } else {
    await db.insert(payment).values({
      sale_id: saleRow!.id, method: data.payment_method, amount: String(totalAmount),
      mpesa_receipt: mpesaRef,
      mpesa_checkout_id: stk?.checkout_request_id ?? null,
      reference: data.payment_method === "card" ? (data.card_reference ?? null) : null,
    })
  }

  // A credit sale is owed by its customer: find or create them by phone and
  // add the debt to the credit ledger (ADR-026).
  let creditCustomerId: string | null = null
  if (credit) {
    const r = await recordCreditSale(db, {
      orgId: actor.organizationId, branchId: data.branch_id, saleId: saleRow!.id, shiftId: data.shift_id,
      amount: totalAmount, customerName: data.customer_name!, customerPhone: data.customer_phone!, actorId: actor.userId,
    })
    creditCustomerId = r.customerId
  }

  const items = inserted.map((row) => ({
    ...row,
    selling_price: Number(row.unit_price), unit_price: Number(row.unit_price),
    line_total: Number(row.line_total), discount_percent: Number(row.discount_percent),
  }))

  const [org] = await db.select({ name: organization.name }).from(organization)
    .where(eq(organization.id, actor.organizationId)).limit(1)
  const [settingsRow] = await db.select({ settings: org_settings.settings }).from(org_settings)
    .where(eq(org_settings.organization_id, actor.organizationId)).limit(1)
  const paperWidth = (settingsRow?.settings as { receipt_paper_width?: string } | undefined)?.receipt_paper_width ?? "80mm"

  const saleOut = {
    ...saleRow,
    subtotal: Number(saleRow!.subtotal), discount_amount: Number(saleRow!.discount_amount),
    tax_amount: Number(saleRow!.tax_amount), total_amount: Number(saleRow!.total_amount),
    amount_tendered: credit ? 0 : data.amount_tendered, change_given: credit ? 0 : data.change_given,
    mpesa_reference: mpesaRef, customer_name: saleRow!.customer_name, customer_phone: saleRow!.customer_phone,
    customer_id: creditCustomerId ?? saleRow!.customer_id,
    org_name: org?.name ?? null,
  }
  return { sale: saleOut, items, paperWidth }
}

/** The response for an error thrown by `createSale`, or null if it isn't one
 *  of ours (the caller rethrows). */
export function saleErrorResponse(e: unknown): NextResponse | null {
  if (e instanceof CreditNotAllowedError) {
    // 422, not 403: an offline-queued sale refused with 403 would be kept in
    // the queue as "signed out" forever; 422 sends it to the dead-letter store.
    return NextResponse.json({ error: e.message, code: "credit_not_allowed" }, { status: 422 })
  }
  if (e instanceof InvalidCreditCustomerError) {
    return NextResponse.json({ error: e.message, code: "invalid_credit_customer" }, { status: 400 })
  }
  if (e instanceof MpesaNotConfirmedError) {
    return NextResponse.json({ error: e.message, code: "mpesa_not_confirmed" }, { status: 409 })
  }
  if (e instanceof UnpricedProductError) {
    return NextResponse.json(
      { error: `${e.productName} has no price yet. Set its selling price in Products, then try again.`, code: "unpriced_product" },
      { status: 409 },
    )
  }
  if (e instanceof InvalidProductError) {
    return NextResponse.json(
      { error: `Unknown product: ${e.productName}`, code: "invalid_product" },
      { status: 400 },
    )
  }
  if (e instanceof InsufficientStockError) {
    const names = e.shortfalls.map((s) => `${s.product_name} (have ${s.available}, need ${s.requested})`).join(", ")
    // `error` carries the user-facing text (postJson surfaces it to a toast);
    // `code` + `shortfalls` are for programmatic handling (offline sync).
    return NextResponse.json(
      { error: `Not enough stock: ${names}`, code: "insufficient_stock", shortfalls: e.shortfalls },
      { status: 409 },
    )
  }
  // Concurrent re-sync of the same offline sale hit the offline_reference unique
  // constraint — it's already recorded, so treat as success (idempotent).
  if (e && typeof e === "object" && "code" in e && (e as { code?: string }).code === "23505") {
    return NextResponse.json({ deduped: true }, { status: 200 })
  }
  return null
}
