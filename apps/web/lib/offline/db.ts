import Dexie, { type Table } from "dexie"
import type { ProductWithStock, CartItem } from "@pharmatrack/types"

export interface OfflineSale {
  id?: number
  saleId: string
  branchId: string
  cashierId: string
  shiftId: string | null
  items: CartItem[]
  discount: number
  paymentMethod: "cash" | "mpesa" | "card" | "split" | "credit"
  amountTendered: number | null
  mpesaReference: string | null
  /** Card only: approval code / last 4 (optional). Absent on sales queued before card existed. */
  cardReference?: string | null
  cashAmount: number | null
  mpesaAmount: number | null
  customerPhone: string | null
  /** Credit sales only (ADR-026): who owes it. */
  customerName?: string | null
  createdAt: string
  // 0 = queued, 1 = synced. NUMBER, not boolean: IndexedDB cannot index booleans,
  // so a boolean `synced` is excluded from the `synced` index and the unsynced
  // query (`.where("synced").equals(0)`) would never find it → sales never sync.
  synced: 0 | 1
}

/** A queued sale the server permanently rejected (e.g. 409 insufficient
 *  stock). Kept — never silently deleted — so a manager can reconcile the
 *  cash/stock by hand, then dismiss it. */
export interface DeadLetterSale {
  id?: number
  saleId: string
  sale: OfflineSale
  status: number
  error: string
  failedAt: string
}

interface CachedProduct extends ProductWithStock {
  cachedAt: number
}

class PharmaTrackDB extends Dexie {
  products!: Table<CachedProduct, string>
  offlineSales!: Table<OfflineSale, number>
  deadLetters!: Table<DeadLetterSale, number>

  constructor() {
    super("pharmatrack-pos")
    this.version(1).stores({
      products: "product_id, gtin, barcode_raw, branch_id, cachedAt",
      offlineSales: "++id, saleId, branchId, synced, createdAt",
    })
    // v2: migrate any existing queue rows whose `synced` was stored as a boolean
    // (and were therefore invisible to the `synced` index) to 0/1 so they can
    // finally sync. Same store shape — just rewrites the values.
    this.version(2).stores({
      products: "product_id, gtin, barcode_raw, branch_id, cachedAt",
      offlineSales: "++id, saleId, branchId, synced, createdAt",
    }).upgrade(async (tx) => {
      await tx.table("offlineSales").toCollection().modify((s: OfflineSale) => {
        s.synced = s.synced ? 1 : 0
      })
    })
    // v3: dead-letter store for sales the server permanently rejects.
    this.version(3).stores({
      products: "product_id, gtin, barcode_raw, branch_id, cachedAt",
      offlineSales: "++id, saleId, branchId, synced, createdAt",
      deadLetters: "++id, saleId, failedAt",
    })
  }
}

export const posDB = new PharmaTrackDB()

export async function cacheProduct(product: ProductWithStock) {
  await posDB.products.put({ ...product, cachedAt: Date.now() })
}

export async function cacheProducts(products: ProductWithStock[]) {
  if (products.length === 0) return
  const now = Date.now()
  await posDB.products.bulkPut(products.map((p) => ({ ...p, cachedAt: now })))
}

/** Offline product search over the local cache (name / brand / GTIN). */
export async function searchCachedProducts(
  query: string,
  branchId: string,
  limit = 20,
): Promise<CachedProduct[]> {
  const q = query.trim().toLowerCase()
  const all = await posDB.products.where("branch_id").equals(branchId).toArray()
  const matched = !q
    ? all
    : all.filter(
        (p) =>
          p.name?.toLowerCase().includes(q) ||
          p.brand_name?.toLowerCase().includes(q) ||
          p.gtin?.includes(q),
      )
  return matched.slice(0, limit)
}

export async function getCachedProduct(
  barcode: string,
  branchId: string,
): Promise<CachedProduct | undefined> {
  const byGtin = await posDB.products.where("gtin").equals(barcode).first()
  if (byGtin?.branch_id === branchId) return byGtin

  const byRaw = await posDB.products.where("barcode_raw").equals(barcode).first()
  if (byRaw?.branch_id === branchId) return byRaw

  return undefined
}

export async function queueOfflineSale(sale: Omit<OfflineSale, "id">) {
  return posDB.transaction("rw", posDB.offlineSales, posDB.products, async () => {
    const id = await posDB.offlineSales.add(sale)
    // Take the units off the cached stock so the next offline search (and the
    // cart's stock cap) reflects what's actually left on the shelf.
    const qty = new Map<string, number>()
    for (const i of sale.items) qty.set(i.product_id, (qty.get(i.product_id) ?? 0) + i.quantity)
    const cached = await posDB.products.bulkGet([...qty.keys()])
    const updated = cached
      .filter((p): p is CachedProduct => !!p)
      .map((p) => ({ ...p, stock_on_hand: Math.max(0, Number(p.stock_on_hand ?? 0) - (qty.get(p.product_id!) ?? 0)) }))
    if (updated.length) await posDB.products.bulkPut(updated)
    return id
  })
}

export async function getUnsyncedSales(): Promise<OfflineSale[]> {
  return posDB.offlineSales.where("synced").equals(0).toArray()
}

export async function markSaleSynced(id: number) {
  return posDB.offlineSales.update(id, { synced: 1 })
}

/** Remove a queued sale that can never sync (e.g. malformed payload). */
export async function deleteOfflineSale(id: number) {
  return posDB.offlineSales.delete(id)
}

/** Move a permanently-rejected queued sale to the dead-letter store. */
export async function moveToDeadLetter(sale: OfflineSale, status: number, error: string) {
  await posDB.transaction("rw", posDB.offlineSales, posDB.deadLetters, async () => {
    const { id: _id, ...rest } = sale
    await posDB.deadLetters.add({ saleId: sale.saleId, sale: rest as OfflineSale, status, error, failedAt: new Date().toISOString() })
    if (sale.id != null) await posDB.offlineSales.delete(sale.id)
  })
}

export async function dismissDeadLetter(id: number) {
  return posDB.deadLetters.delete(id)
}
