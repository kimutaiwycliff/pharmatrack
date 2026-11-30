/** One local sale's money by channel, in cents. A split sale's cash part is
 *  its amount_tendered (what the sync payload stores for split); the rest is
 *  M-Pesa — not the whole sale, as these totals used to count it. */
export function localSaleChannels(s: { paymentMethod: string; totalAmountCents: number; amountTenderedCents: number | null }) {
  const total = s.totalAmountCents
  switch (s.paymentMethod) {
    case "cash": return { cash: total, mpesa: 0, card: 0 }
    case "mpesa": return { cash: 0, mpesa: total, card: 0 }
    case "card": return { cash: 0, mpesa: 0, card: total }
    case "split": {
      const cash = Math.min(total, Math.max(0, s.amountTenderedCents ?? 0))
      return { cash, mpesa: total - cash, card: 0 }
    }
    default: return { cash: 0, mpesa: 0, card: 0 }
  }
}
