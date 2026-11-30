import { describe, expect, it } from "vitest"
import { localSaleChannels } from "../channels"

describe("localSaleChannels", () => {
  it("splits a split sale by its cash part (amount tendered), not all M-Pesa", () => {
    expect(localSaleChannels({ paymentMethod: "split", totalAmountCents: 100_000, amountTenderedCents: 30_000 })).toEqual({ cash: 30_000, mpesa: 70_000, card: 0 })
  })
  it("caps a split's cash part at the total and treats a missing one as all M-Pesa", () => {
    expect(localSaleChannels({ paymentMethod: "split", totalAmountCents: 500, amountTenderedCents: 900 })).toEqual({ cash: 500, mpesa: 0, card: 0 })
    expect(localSaleChannels({ paymentMethod: "split", totalAmountCents: 500, amountTenderedCents: null })).toEqual({ cash: 0, mpesa: 500, card: 0 })
  })
  it("counts a cash sale at its total, not the cash handed over", () => {
    expect(localSaleChannels({ paymentMethod: "cash", totalAmountCents: 450, amountTenderedCents: 1_000 })).toEqual({ cash: 450, mpesa: 0, card: 0 })
  })
  it("buckets card and M-Pesa sales", () => {
    expect(localSaleChannels({ paymentMethod: "card", totalAmountCents: 700, amountTenderedCents: 700 }).card).toBe(700)
    expect(localSaleChannels({ paymentMethod: "mpesa", totalAmountCents: 700, amountTenderedCents: null }).mpesa).toBe(700)
  })
})
