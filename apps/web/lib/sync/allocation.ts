import { and, eq, gt, inArray, isNull, ne, sql } from "drizzle-orm"
import { counter_order, counter_order_item, device_stock_allocation, product_batch, type DrizzleDB } from "@pharmatrack/db"
import { reservationExpiry } from "./time"

// ADR-023 — one shared stock pool. Every till in a branch sells from the
// branch's real stock; nothing is split between devices any more.
//
// The `device_stock_allocation` rows ("allowances") stay only for wire
// compatibility: Android/browser/desktop tills sell min(allowance, the stock
// they last downloaded − their own unsynced sales). Setting each allowance to
// the whole pool (stock − cashier-station order holds) makes every installed
// till behave as a shared pool without an app update, while the local stock
// figure keeps a till from selling more than it believes is on the shelf.
// Another till's allowance is therefore NOT a hold, and web sales ignore it.
// A shortfall found when an offline sale uploads is recorded and flagged as an
// "oversell" sync issue (lib/sync/push.ts); the sale always stands.

/** What a till may sell of one product: the whole pool, never negative. */
export function poolAllowance(stock: number, orderHeld: number): number {
  return Math.max(0, stock - orderHeld)
}

/** A top-up for an online till that ran short: up to `wanted`, from the pool. */
export function poolGrant(stock: number, orderHeld: number, wanted: number): number {
  return Math.min(poolAllowance(stock, orderHeld), Math.max(0, Math.floor(wanted)))
}

/** Units of each product held by cashier-station orders waiting for payment
 *  (ADR-021): open, not expired, line not removed. An expired order simply
 *  stops counting — no job needed. Optionally excluding one order (the one
 *  being collected). Returns nothing for branches that never used the add-on. */
export async function reservedByOrders(db: DrizzleDB, branchId: string, productIds?: string[], excludeOrderId?: string) {
  const rows = await db.select({
    product_id: counter_order_item.product_id,
    qty: sql<string>`sum(${counter_order_item.quantity})`,
  }).from(counter_order_item)
    .innerJoin(counter_order, eq(counter_order.id, counter_order_item.order_id))
    .where(and(
      eq(counter_order.branch_id, branchId),
      eq(counter_order.status, "awaiting_payment"),
      gt(counter_order.expires_at, sql`now()`),
      isNull(counter_order_item.removed_at),
      productIds && productIds.length > 0 ? inArray(counter_order_item.product_id, productIds) : undefined,
      excludeOrderId ? ne(counter_order.id, excludeOrderId) : undefined,
    ))
    .groupBy(counter_order_item.product_id)
  return new Map(rows.filter((r) => r.product_id).map((r) => [r.product_id!, Number(r.qty)]))
}

/** Sum per-product hold maps (devices + orders). */
export function mergeHolds(...maps: Array<Map<string, number>>): Map<string, number> {
  const out = new Map<string, number>()
  for (const m of maps) for (const [k, v] of m) out.set(k, (out.get(k) ?? 0) + v)
  return out
}

async function branchStock(db: DrizzleDB, branchId: string, productIds?: string[]) {
  const rows = await db.select({
    product_id: product_batch.product_id,
    qty: sql<string>`sum(${product_batch.quantity_remaining})`,
  }).from(product_batch)
    .where(and(
      eq(product_batch.branch_id, branchId), gt(product_batch.quantity_remaining, 0),
      productIds && productIds.length > 0 ? inArray(product_batch.product_id, productIds) : undefined,
    ))
    .groupBy(product_batch.product_id)
  return new Map(rows.map((r) => [r.product_id, Number(r.qty)]))
}

/**
 * Replace a device's allowances with the whole pool. Call only when the
 * device has no unsynced sales. Serialised per branch with an advisory lock.
 * `share` is always 1 (older apps read the field).
 */
export async function refreshAllocation(db: DrizzleDB, dev: { id: string; branch_id: string }) {
  await db.execute(sql`select pg_advisory_xact_lock(hashtext(${"alloc:" + dev.branch_id}))`)
  await db.delete(device_stock_allocation).where(eq(device_stock_allocation.device_id, dev.id))
  const [stock, orderHeld] = await Promise.all([branchStock(db, dev.branch_id), reservedByOrders(db, dev.branch_id)])
  const until = reservationExpiry()
  const rows = [...stock.entries()]
    .map(([product_id, qty]) => ({ product_id, quantity: poolAllowance(qty, orderHeld.get(product_id) ?? 0) }))
    .filter((r) => r.quantity > 0)
  for (let i = 0; i < rows.length; i += 500) {
    await db.insert(device_stock_allocation).values(rows.slice(i, i + 500).map((r) => ({
      device_id: dev.id, product_id: r.product_id, quantity: r.quantity, reserved_until: until,
    })))
  }
  return { allowances: new Map(rows.map((r) => [r.product_id, r.quantity])), reservedUntil: until, share: 1 }
}

/** Grant more of one product to an online device, from the shared pool. */
export async function topUpAllocation(db: DrizzleDB, dev: { id: string; branch_id: string }, productId: string, wanted: number) {
  await db.execute(sql`select pg_advisory_xact_lock(hashtext(${"alloc:" + dev.branch_id}))`)
  const [stock, orderHeld] = await Promise.all([
    branchStock(db, dev.branch_id, [productId]), reservedByOrders(db, dev.branch_id, [productId]),
  ])
  const grant = poolGrant(stock.get(productId) ?? 0, orderHeld.get(productId) ?? 0, wanted)
  const until = reservationExpiry()
  if (grant > 0) {
    await db.insert(device_stock_allocation).values({ device_id: dev.id, product_id: productId, quantity: grant, reserved_until: until })
      .onConflictDoUpdate({
        target: [device_stock_allocation.device_id, device_stock_allocation.product_id],
        set: {
          quantity: sql`case when ${device_stock_allocation.reserved_until} > now() then ${device_stock_allocation.quantity} else 0 end + ${grant}`,
          reserved_until: until, updated_at: sql`now()`,
        },
      })
  }
  const [row] = await db.select({ quantity: device_stock_allocation.quantity }).from(device_stock_allocation)
    .where(and(eq(device_stock_allocation.device_id, dev.id), eq(device_stock_allocation.product_id, productId)))
  return { granted: grant, allowance: row?.quantity ?? 0, reservedUntil: until }
}

/** A synced device sale uses up its allowance. */
export async function consumeAllowance(db: DrizzleDB, deviceId: string, productId: string, qty: number) {
  await db.update(device_stock_allocation)
    .set({ quantity: sql`greatest(0, ${device_stock_allocation.quantity} - ${qty})`, updated_at: sql`now()` })
    .where(and(eq(device_stock_allocation.device_id, deviceId), eq(device_stock_allocation.product_id, productId)))
}
