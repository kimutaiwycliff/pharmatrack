import { describe, expect, it } from "vitest"
import { poolAllowance, poolGrant } from "../allocation"

// ADR-023: every till sells from the whole branch pool; only cashier-station
// order holds are taken out. Another till's allowance is never subtracted.
describe("shared stock pool", () => {
  it("gives each till the whole pool", () => {
    expect(poolAllowance(10, 0)).toBe(10)
    // Two tills on the same branch both see all 10 — no 50/50 split.
    expect([poolAllowance(10, 0), poolAllowance(10, 0)]).toEqual([10, 10])
  })

  it("keeps stock held for cashier-station orders out of the pool", () => {
    expect(poolAllowance(10, 3)).toBe(7)
    expect(poolAllowance(2, 5)).toBe(0) // over-held (e.g. a write-off): nothing, never negative
  })

  it("lets a single last box be sold on any till", () => {
    expect(poolAllowance(1, 0)).toBe(1)
  })

  it("tops up from the pool, never more than asked or than exists", () => {
    expect(poolGrant(10, 0, 4)).toBe(4)
    expect(poolGrant(10, 8, 4)).toBe(2)
    expect(poolGrant(10, 0, 2.9)).toBe(2)
    expect(poolGrant(10, 0, -1)).toBe(0)
    expect(poolGrant(0, 0, 3)).toBe(0)
  })
})
