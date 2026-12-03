/**
 * ADR-022 — golden fixtures shared with the Kotlin Android app.
 *
 * Runs the real @pharmatrack/core functions over fixed inputs and writes
 * packages/core/fixtures/*.json (input → expected output). The Kotlin port in
 * apps/android/core/domain loads the same files in its unit tests, so a rule
 * changed here without changing Kotlin (or the other way round) fails CI.
 *
 *   pnpm --filter @pharmatrack/core fixtures
 *
 * Add cases freely; never hand-edit the JSON.
 */
import { mkdirSync, writeFileSync } from "node:fs"
import { dirname, join } from "node:path"
import { fileURLToPath } from "node:url"
import { applyDiscount, formatKES, fromCents, toCents } from "../src/money"
import { normalizeKePhone } from "../src/phone"
import { normalizeGTIN, parseBarcode } from "../src/barcode/parser"

const outDir = join(dirname(fileURLToPath(import.meta.url)), "..", "fixtures")
mkdirSync(outDir, { recursive: true })

type Case = { input: unknown; expected?: unknown; error?: true }

function cases<I>(inputs: I[], fn: (i: I) => unknown): Case[] {
  return inputs.map((input) => {
    try {
      return { input, expected: fn(input) }
    } catch {
      return { input, error: true }
    }
  })
}

function write(name: string, data: Record<string, Case[]>) {
  writeFileSync(join(outDir, `${name}.json`), JSON.stringify(data, null, 2) + "\n")
  console.log(`fixtures/${name}.json: ${Object.values(data).reduce((n, c) => n + c.length, 0)} cases`)
}

// Local calendar date: parseGS1 builds dates with `new Date(y, m, d)`.
const ymd = (d?: Date) =>
  d ? `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}` : null

write("money", {
  toCents: cases(
    ["0", "1", "3.5", "3.50", "3.505", "3.504", "3.999", "0.01", "0.005", "0.004", "-3.50", "-0.015",
      "123456.78", "999999999.99", " 12.30 ", "12.", ".5", "abc", "1e3", "", "1,000", "00012.10"],
    (s) => toCents(s),
  ),
  fromCents: cases([0, 1, 9, 10, 99, 100, 350, 12345600, -1, -350, -12345600, 100000000000], fromCents),
  formatKES: cases([0, 5, 350, 100000, 12345600, 99999999999, -350, -100000], formatKES),
  applyDiscount: cases(
    [[1000, 0], [1000, 100], [1000, 10], [999, 10], [995, 5], [1, 50], [3, 50], [5, 50], [12345, 12.5],
      [1000, 101], [1000, -1], [-1000, 10]] as Array<[number, number]>,
    ([c, p]) => applyDiscount(c, p),
  ),
})

write("phone", {
  normalizeKePhone: cases(
    ["712345678", "712 345 678", "0712345678", "254712345678", "+254712345678", "+254 712-345-678",
      "(0712) 345 678", "0112345678", "112345678", "0712", "+447911123456", "", "   ", "07123456789"],
    (s) => normalizeKePhone(s),
  ),
})

write("barcode", {
  normalizeGTIN: cases(["06001234567890", "16001234567890", "6001234567890", "12345678"], normalizeGTIN),
  parseBarcode: cases(
    [
      "6001234567890",
      "12345670",
      "ABC-123",
      "abc123",
      "]d201061234567890121727113010LOT7A",
      "]d20106123456789012\x1D10LOT7A\x1D17271130",
      "010612345678901210LOT7A\x1D17271100",
      "0106123456789012172711301 0LOT",
      "010612345678901210LOT7A17271130",
      "010612345678901210LOT7A",
      "0106123456789012172812002112345",
      "]C10106123456789012",
    ],
    (raw) => {
      const r = parseBarcode(raw)
      return {
        type: r.type,
        gtin: r.gtin ?? null,
        batchNumber: r.batchNumber ?? null,
        expiryDate: ymd(r.expiryDate),
        serialNumber: r.serialNumber ?? null,
      }
    },
  ),
})
