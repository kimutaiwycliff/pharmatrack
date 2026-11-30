import "server-only"
import { inArray } from "drizzle-orm"
import { payment, type DrizzleDB } from "@pharmatrack/db"
import { channelCentsBySale, type ChannelCents, type ChannelPayment, type ChannelSale } from "@pharmatrack/core"

// Postgres caps a statement at 65 535 bind parameters; a year-long report can
// hold more sales than that, so look payments up in slices.
const CHUNK = 5_000

/** Payment rows for the given sales (RLS-scoped through `db`). */
export async function loadPayments(db: DrizzleDB, saleIds: readonly string[]): Promise<ChannelPayment[]> {
  const out: ChannelPayment[] = []
  for (let i = 0; i < saleIds.length; i += CHUNK) {
    const slice = saleIds.slice(i, i + CHUNK)
    const rows = await db.select({ sale_id: payment.sale_id, method: payment.method, amount: payment.amount })
      .from(payment).where(inArray(payment.sale_id, slice))
    out.push(...rows)
  }
  return out
}

/** Each sale's money by channel (cash / M-Pesa / card), from its payment rows. */
export async function loadSaleChannels(db: DrizzleDB, sales: readonly ChannelSale[]): Promise<Map<string, ChannelCents>> {
  if (sales.length === 0) return new Map()
  return channelCentsBySale(sales, await loadPayments(db, sales.map((s) => s.id)))
}
