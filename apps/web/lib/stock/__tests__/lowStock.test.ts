import { describe, expect, it, vi } from "vitest"
vi.mock("@pharmatrack/db", () => ({ sale: {}, sale_item: {} }))
import { isLowStock } from "../lowStock"

describe("isLowStock", () => {
  it("flags a selling product at or below its reorder level", () => {
    expect(isLowStock(3, 5, true)).toBe(true)
    expect(isLowStock(5, 5, true)).toBe(true)
    expect(isLowStock(9, null, true)).toBe(true) // default level 10
  })
  it("does not flag slow movers, healthy stock or empty shelves", () => {
    expect(isLowStock(3, 5, false)).toBe(false) // not sold in 90 days
    expect(isLowStock(6, 5, true)).toBe(false)
    expect(isLowStock(0, 5, true)).toBe(false) // that's out of stock, counted separately
  })
})
