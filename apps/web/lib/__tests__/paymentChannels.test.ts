import { describe, expect, it } from "vitest"
import { addChannels, channelCentsBySale, channelsTotal, emptyChannels, saleChannelCents } from "@pharmatrack/core"

describe("saleChannelCents", () => {
  it("uses the real split amounts from payment rows, not 50/50", () => {
    const c = saleChannelCents({ payment_method: "split", total_amount: "1000.00" }, [
      { method: "cash", amount: "300.00" },
      { method: "mpesa", amount: "700.00" },
    ])
    expect(c).toEqual({ cash: 30000, mpesa: 70000, card: 0, credit: 0, unallocated: 0 })
  })

  it("counts card payments as card", () => {
    expect(saleChannelCents({ payment_method: "card", total_amount: "450.50" }, [{ method: "card", amount: "450.50" }]))
      .toEqual({ cash: 0, mpesa: 0, card: 45050, credit: 0, unallocated: 0 })
  })

  it("falls back to the sale's method when it has no payment rows", () => {
    expect(saleChannelCents({ payment_method: "mpesa", total_amount: 250 }, [])).toEqual({ cash: 0, mpesa: 25000, card: 0, credit: 0, unallocated: 0 })
    expect(saleChannelCents({ payment_method: "card", total_amount: "99.99" }, []).card).toBe(9999)
  })

  it("never guesses a split sale with no payment rows — it is unallocated", () => {
    expect(saleChannelCents({ payment_method: "split", total_amount: "100.00" }, [])).toEqual({ cash: 0, mpesa: 0, card: 0, credit: 0, unallocated: 10000 })
  })

  it("puts unknown payment methods in unallocated", () => {
    expect(saleChannelCents({ payment_method: "cash", total_amount: "10" }, [{ method: "voucher", amount: "10" }]).unallocated).toBe(1000)
  })

  it("adds without float drift", () => {
    const c = saleChannelCents({ payment_method: "split", total_amount: "0.30" }, [
      { method: "cash", amount: "0.10" },
      { method: "cash", amount: "0.20" },
    ])
    expect(c.cash).toBe(30)
  })
})

describe("channelCentsBySale", () => {
  it("groups payment rows per sale and ignores rows for other sales", () => {
    const m = channelCentsBySale(
      [
        { id: "a", payment_method: "split", total_amount: "500" },
        { id: "b", payment_method: "cash", total_amount: "200" },
      ],
      [
        { sale_id: "a", method: "cash", amount: "100" },
        { sale_id: "a", method: "mpesa", amount: "400" },
        { sale_id: "zzz", method: "card", amount: "999" },
      ],
    )
    expect(m.get("a")).toEqual({ cash: 10000, mpesa: 40000, card: 0, credit: 0, unallocated: 0 })
    expect(m.get("b")).toEqual({ cash: 20000, mpesa: 0, card: 0, credit: 0, unallocated: 0 })
    expect(m.size).toBe(2)
  })
})

describe("addChannels / channelsTotal", () => {
  it("sums per channel", () => {
    const sum = addChannels({ cash: 1, mpesa: 2, card: 3, credit: 5, unallocated: 4 }, { cash: 10, mpesa: 20, card: 30, credit: 50, unallocated: 40 })
    expect(sum).toEqual({ cash: 11, mpesa: 22, card: 33, credit: 55, unallocated: 44 })
    expect(channelsTotal(sum)).toBe(165)
    expect(channelsTotal(emptyChannels())).toBe(0)
  })
})
