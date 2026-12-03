// Where the money came in: cash, M-Pesa or card.
//
// `sale.payment_method` is only a label ("cash" | "mpesa" | "card" | "split")
// and can't say how much of a split sale was cash. The `payment` table can —
// every sale path (POS, offline sync, cashier station) writes one row per
// method actually used. So reports bucket from payment rows, and fall back to
// the sale label only for a sale that somehow has none. A split sale with no
// rows can't be divided honestly, so it lands in `unallocated` rather than
// being guessed at (the old reports split it 50/50).
//
// All arithmetic in integer cents (ADR-008).

import { toCents, type Cents } from "./money"

/** `credit` is sold but not yet paid (ADR-026): revenue, not money in hand. */
export const PAYMENT_CHANNELS = ["cash", "mpesa", "card", "credit"] as const
export type PaymentChannel = (typeof PAYMENT_CHANNELS)[number]

export interface ChannelCents {
  cash: Cents
  mpesa: Cents
  card: Cents
  /** Sold on credit: owed by the customer, not yet received. */
  credit: Cents
  /** Money we can't attribute to a channel (legacy split sales without payment rows). */
  unallocated: Cents
}

export interface ChannelSale {
  id: string
  payment_method: string
  total_amount: string | number
}

export interface ChannelPayment {
  sale_id: string
  method: string
  amount: string | number
}

export const emptyChannels = (): ChannelCents => ({ cash: 0, mpesa: 0, card: 0, credit: 0, unallocated: 0 })

const isChannel = (m: string): m is PaymentChannel => (PAYMENT_CHANNELS as readonly string[]).includes(m)

/** One sale's money by channel. `payments` are that sale's payment rows. */
export function saleChannelCents(sale: Pick<ChannelSale, "payment_method" | "total_amount">, payments: readonly Pick<ChannelPayment, "method" | "amount">[]): ChannelCents {
  const out = emptyChannels()
  if (payments.length > 0) {
    for (const p of payments) {
      const c = toCents(p.amount)
      if (isChannel(p.method)) out[p.method] += c
      else out.unallocated += c
    }
    return out
  }
  const total = toCents(sale.total_amount)
  if (isChannel(sale.payment_method)) out[sale.payment_method] += total
  else out.unallocated += total
  return out
}

/** Channel totals for each sale, keyed by sale id. Payment rows for sales not in `sales` are ignored. */
export function channelCentsBySale(sales: readonly ChannelSale[], payments: readonly ChannelPayment[]): Map<string, ChannelCents> {
  const rows = new Map<string, ChannelPayment[]>()
  for (const p of payments) {
    const list = rows.get(p.sale_id)
    if (list) list.push(p)
    else rows.set(p.sale_id, [p])
  }
  const out = new Map<string, ChannelCents>()
  for (const s of sales) out.set(s.id, saleChannelCents(s, rows.get(s.id) ?? []))
  return out
}

/** a + b, per channel (new object). */
export function addChannels(a: ChannelCents, b: ChannelCents): ChannelCents {
  return { cash: a.cash + b.cash, mpesa: a.mpesa + b.mpesa, card: a.card + b.card, credit: a.credit + b.credit, unallocated: a.unallocated + b.unallocated }
}

/** Sum of all channels, unallocated included. */
export const channelsTotal = (c: ChannelCents): Cents => c.cash + c.mpesa + c.card + c.credit + c.unallocated
