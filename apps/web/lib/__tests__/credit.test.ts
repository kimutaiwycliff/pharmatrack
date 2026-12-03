import { describe, expect, it } from "vitest"
import { isValidKeMobile, keMobileError, resolvePermissions } from "@pharmatrack/core"
import { buildSalePayload, cashCollectedCents, SalePayloadError } from "@pharmatrack/core/sync"
import { creditCustomerProblem } from "@/lib/credit/ledger"
import { signedCents } from "@/lib/credit/queries"

// Sales on credit (ADR-026).

describe("Kenyan mobile validation for credit customers", () => {
  it.each(["0712345678", "0112345678", "712345678", "+254712345678", "254 712 345 678", "0712-345-678"])("accepts %s", (n) => {
    expect(isValidKeMobile(n)).toBe(true)
    expect(keMobileError(n)).toBeNull()
  })

  it("says how many digits a 07… number has when it's the wrong length", () => {
    expect(keMobileError("071234567")).toMatch(/10 digits; this has 9/)
    expect(keMobileError("07123456789")).toMatch(/10 digits; this has 11/)
  })

  it("refuses landlines, foreign numbers, letters and blanks", () => {
    expect(isValidKeMobile("0201234567")).toBe(false)
    expect(isValidKeMobile("+15551234567")).toBe(false)
    expect(keMobileError("07l2345678")).toMatch(/digits only/)
    expect(keMobileError("")).toMatch(/Enter the customer's phone/)
    expect(keMobileError("2547123456")).toMatch(/7 digits after 254/)
  })

  it("needs a name of at least two letters", () => {
    expect(creditCustomerProblem(" A ", "0712345678")).toMatch(/name/)
    expect(creditCustomerProblem("Wanjiku", "0712345678")).toBeNull()
    expect(creditCustomerProblem("Wanjiku", "12345")).not.toBeNull()
  })
})

describe("credit sale payload", () => {
  const base = {
    clientId: "6beee74f-823b-4c84-a0dd-dc8f1559cf92", receiptNumber: "AB-261203-0001", cashierId: "u1", shiftClientId: null, soldAtMs: Date.UTC(2026, 11, 3, 9),
    lines: [{ productId: "p1", productName: "Amoxicillin", productStrength: "500mg", baseUnit: "cap", quantity: 3, unitPriceCents: 500, discountPercent: 0, isControlled: false }],
  }

  it("records the customer, normalized, with nothing tendered", () => {
    const p = buildSalePayload({ ...base, payment: { method: "credit", customerName: "  Wanjiku Kamau ", customerPhone: "0712 345 678" } })
    expect(p.payment_method).toBe("credit")
    expect(p.customer_name).toBe("Wanjiku Kamau")
    expect(p.customer_phone).toBe("+254712345678")
    expect(p.amount_tendered).toBe(0)
    expect(p.change_given).toBe(0)
    expect(p.total_amount).toBe(15)
  })

  it("refuses a fake number", () => {
    expect(() => buildSalePayload({ ...base, payment: { method: "credit", customerName: "Wanjiku", customerPhone: "0712" } })).toThrow(SalePayloadError)
  })

  it("puts no cash in the drawer", () => {
    expect(cashCollectedCents({ method: "credit", customerName: "W", customerPhone: "0712345678" }, 1500)).toBe(0)
  })
})

describe("credit ledger maths", () => {
  it("adds sales and takes away repayments, write-offs and reversals", () => {
    expect(signedCents("sale", "15.00")).toBe(1500)
    expect(signedCents("repayment", "10.50")).toBe(-1050)
    expect(signedCents("write_off", 5)).toBe(-500)
    expect(signedCents("reversal", "15")).toBe(-1500)
  })
})

describe("credit permissions", () => {
  it("lets owner, manager and pharmacist sell on credit; not cashiers", () => {
    for (const r of ["owner", "manager", "pharmacist"]) expect(resolvePermissions(r)).toContain("pos.credit")
    expect(resolvePermissions("cashier")).not.toContain("pos.credit")
  })

  it("leaves write-offs to the owner by default", () => {
    expect(resolvePermissions("owner")).toContain("credit.write_off")
    expect(resolvePermissions("manager")).not.toContain("credit.write_off")
    expect(resolvePermissions("pharmacist")).toContain("credit.manage")
  })
})
