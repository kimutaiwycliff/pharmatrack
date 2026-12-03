import { getUnsyncedSales, markSaleSynced, deleteOfflineSale, moveToDeadLetter } from "./db"
import { isUuid } from "@/lib/utils"

export interface SyncResult {
  synced: number
  dropped: number
  /** Server rejected permanently (e.g. 409 insufficient stock) — moved to the
   *  dead-letter store for a manager to reconcile (never silently deleted). */
  rejected: number
  /** The browser's sign-in expired — sales stay queued until someone signs in again. */
  authRequired: boolean
}

/**
 * Flush queued offline sales to the server. Malformed entries (which can never
 * succeed — e.g. a missing/empty branch id from an earlier bug) are dropped so
 * one poison record can't block the queue forever. Stops at the first genuine
 * failure (likely still offline) so the rest stay queued.
 */
export async function syncOfflineSales(): Promise<SyncResult> {
  const sales = await getUnsyncedSales()
  let synced = 0
  let dropped = 0
  let rejected = 0
  let authRequired = false

  for (const s of sales) {
    // Drop records that would always fail server validation.
    const valid =
      isUuid(s.branchId) &&
      Array.isArray(s.items) &&
      s.items.length > 0 &&
      s.items.every((i) => isUuid(i.product_id))
    if (!valid) {
      if (s.id != null) await deleteOfflineSale(s.id)
      dropped++
      continue
    }

    try {
      const res = await fetch("/api/sales", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          branch_id: s.branchId,
          shift_id: s.shiftId,
          items: s.items,
          discount_amount: s.discount,
          payment_method: s.paymentMethod,
          amount_tendered: s.amountTendered,
          change_given: null,
          mpesa_reference: s.mpesaReference,
          card_reference: s.cardReference ?? null,
          cash_amount: s.cashAmount,
          mpesa_amount: s.mpesaAmount,
          customer_name: s.customerName ?? null,
          customer_phone: s.customerPhone,
          offline_reference: s.saleId, // server can dedupe on this
          sold_at: s.createdAt, // dated when it was sold, not when it synced
        }),
      })
      if (res.ok) {
        if (s.id != null) await markSaleSynced(s.id)
        synced++
      } else if (res.status === 401 || res.status === 403) {
        // Signed out (or the session lost its rights) — not the sale's fault.
        // Keep everything queued; it uploads once someone signs in again.
        authRequired = true
        break
      } else if (res.status >= 400 && res.status < 500 && res.status !== 429) {
        // Permanent rejection (e.g. 409 insufficient stock, 400 invalid) — it can
        // never succeed on retry, so take it out of the queue, but keep it in
        // the dead-letter store: the customer already paid, so someone has to
        // reconcile it.
        const body = (await res.json().catch(() => ({}))) as { error?: string }
        await moveToDeadLetter(s, res.status, body.error ?? `Rejected (HTTP ${res.status})`)
        rejected++
      } else {
        // 5xx / 429 / transient — stop and keep the rest queued for next time.
        break
      }
    } catch {
      break
    }
  }

  return { synced, dropped, rejected, authRequired }
}
