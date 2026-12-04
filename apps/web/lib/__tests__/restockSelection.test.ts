import { describe, expect, it } from "vitest"
import { tickedByDefault } from "../purchasing/restockSelection"

describe("tickedByDefault", () => {
  it("All suggestions ticks every reason", () => {
    for (const r of ["out_of_stock", "low_stock", "demand"] as const) expect(tickedByDefault(r, "all")).toBe(true)
  })
  it("Out of stock & low leaves selling-fast unticked", () => {
    expect(tickedByDefault("out_of_stock", "urgent")).toBe(true)
    expect(tickedByDefault("low_stock", "urgent")).toBe(true)
    expect(tickedByDefault("demand", "urgent")).toBe(false)
  })
  it("I'll pick ticks no suggestion", () => {
    for (const r of ["out_of_stock", "low_stock", "demand"] as const) expect(tickedByDefault(r, "pick")).toBe(false)
  })
  it("products added by hand are always ticked", () => {
    for (const s of ["all", "urgent", "pick"] as const) expect(tickedByDefault("manual", s)).toBe(true)
  })
})
