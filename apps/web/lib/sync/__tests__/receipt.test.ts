import { describe, expect, it } from "vitest"
import { nextReceiptSuffix } from "../receipt"

describe("nextReceiptSuffix", () => {
  it("starts at -2", () => {
    expect(nextReceiptSuffix("D01-261207-0007", new Set())).toBe("D01-261207-0007-2")
  })
  it("skips suffixes already used", () => {
    expect(nextReceiptSuffix("D01-261207-0007", new Set(["D01-261207-0007-2", "D01-261207-0007-3"]))).toBe("D01-261207-0007-4")
  })
  it("ignores unrelated numbers", () => {
    expect(nextReceiptSuffix("D01-261207-0007", new Set(["D01-261207-00071-2"]))).toBe("D01-261207-0007-2")
  })
})
