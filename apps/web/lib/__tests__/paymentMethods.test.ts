import { describe, expect, it } from "vitest"
import { DEFAULT_PAYMENT_METHODS, normalizePaymentMethods, paymentMethodsError, paymentMethodsFrom } from "@pharmatrack/core"
import { buildSalePayload, cashCollectedCents } from "@pharmatrack/core/sync"
import { saleSchema } from "@/lib/sales/create-sale"
import { saleItem } from "@/lib/sync/push-schema"

describe("paymentMethodsFrom", () => {
  it("defaults to what every till offered before the setting (card off)", () => {
    expect(paymentMethodsFrom({})).toEqual({ cash: true, mpesa: true, card: false, split: true, credit: false })
    expect(paymentMethodsFrom(null)).toEqual(DEFAULT_PAYMENT_METHODS)
    expect(paymentMethodsFrom({ payment_methods: "junk" })).toEqual(DEFAULT_PAYMENT_METHODS)
  })

  it("reads a saved choice, filling missing keys from the defaults", () => {
    expect(paymentMethodsFrom({ payment_methods: { card: true } })).toEqual({ cash: true, mpesa: true, card: true, split: true, credit: false })
  })

  it("turns split off when cash or M-Pesa is off", () => {
    expect(paymentMethodsFrom({ payment_methods: { cash: true, mpesa: false, card: true, split: true } }).split).toBe(false)
  })

  it("never yields zero methods (falls back to cash)", () => {
    expect(normalizePaymentMethods({ cash: false, mpesa: false, card: false, split: false, credit: false }).cash).toBe(true)
  })
})

describe("paymentMethodsError", () => {
  it("rejects no methods and split without both parts", () => {
    expect(paymentMethodsError({ cash: false, mpesa: false, card: false, split: false, credit: false })).toMatch(/at least one/)
    expect(paymentMethodsError({ cash: true, mpesa: false, card: false, split: true, credit: false })).toMatch(/Split needs/)
    expect(paymentMethodsError({ cash: false, mpesa: false, card: true, split: false, credit: false })).toBeNull()
  })
})

describe("card sales", () => {
  const line = {
    productId: "33333333-3333-4333-8333-333333333333", productName: "Panadol", productStrength: null, baseUnit: "tablet",
    quantity: 2, unitPriceCents: 5_000, discountPercent: 0, isControlled: false,
  }
  const base = { clientId: "22222222-2222-4222-8222-222222222222", receiptNumber: "D01-261130-0001", cashierId: "u1", shiftClientId: "sh-12345678", soldAtMs: Date.UTC(2026, 10, 30), lines: [line] }

  it("builds a card payload with the approval code and no cash", () => {
    const p = buildSalePayload({ ...base, payment: { method: "card", reference: " 042317 " } })
    expect(p).toMatchObject({ payment_method: "card", card_reference: "042317", total_amount: 100, change_given: 0, mpesa_reference: null })
    expect(cashCollectedCents({ method: "card", reference: null }, 10_000)).toBe(0)
  })

  it("is accepted by the till upload and the online sale schemas", () => {
    const p = buildSalePayload({ ...base, payment: { method: "card", reference: null } })
    const r = saleItem.safeParse(p)
    expect(r.success).toBe(true)
    expect(saleSchema.shape.payment_method.safeParse("card").success).toBe(true)
  })
})
