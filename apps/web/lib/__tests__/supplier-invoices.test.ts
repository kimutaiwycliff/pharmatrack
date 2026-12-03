import { describe, expect, it } from "vitest"
import { InvoiceError, isLegacyAndroid, nairobiToday, requireInvoiceNumber } from "@/lib/purchasing/invoices"
import { emptyInvoice, invoicePayload, invoiceProblem } from "@/components/purchasing/InvoiceFields"
import { invoiceFlags } from "@/components/purchasing/InvoicesList"

const req = (platform?: string) => new Request("http://x/api", { headers: platform ? { "x-pt-platform": platform } : {} })

describe("supplier invoice rules (ADR-025)", () => {
  it("requires an invoice number from the web app", () => {
    expect(() => requireInvoiceNumber({ invoice_date: nairobiToday() }, req())).toThrow(InvoiceError)
    expect(() => requireInvoiceNumber({ invoice_number: "INV-1", invoice_date: nairobiToday() }, req())).not.toThrow()
  })

  it("lets Android apps from before invoice numbers receive without one", () => {
    expect(isLegacyAndroid(req("android"))).toBe(true)
    expect(() => requireInvoiceNumber({ invoice_date: nairobiToday() }, req("android"))).not.toThrow()
  })

  it("refuses an invoice dated in the future", () => {
    const next = new Date(Date.now() + 3 * 86_400_000)
    const future = new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Nairobi" }).format(next)
    expect(() => requireInvoiceNumber({ invoice_number: "INV-1", invoice_date: future }, req())).toThrow(/future/)
  })

  it("form: blocks a missing number, sends trimmed values and an empty total as null", () => {
    expect(invoiceProblem(emptyInvoice())).toMatch(/invoice number/)
    const d = { ...emptyInvoice("  INV-9 "), invoice_total: "", notes: "  " }
    expect(invoiceProblem(d)).toBeNull()
    expect(invoicePayload(d)).toEqual({ invoice_number: "INV-9", invoice_date: d.invoice_date, invoice_total: null, notes: null })
    expect(invoicePayload({ ...d, invoice_total: "1200.50" }).invoice_total).toBe(1200.5)
  })

  it("flags invoices with no number or a total that doesn't match the items", () => {
    expect(invoiceFlags({ invoice_number: "A1", difference: null, uncosted_lines: 0 })).toEqual([])
    expect(invoiceFlags({ invoice_number: null, difference: null, uncosted_lines: 0 })).toEqual(["No invoice number"])
    expect(invoiceFlags({ invoice_number: "A1", difference: 38, uncosted_lines: 0 })[0]).toMatch(/over items/)
    expect(invoiceFlags({ invoice_number: "A1", difference: -5, uncosted_lines: 0 })[0]).toMatch(/under items/)
  })
})
