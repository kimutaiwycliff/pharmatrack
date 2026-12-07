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
import { isValidKeMobile, keMobileError, normalizeKePhone } from "../src/phone"
import { toCSV } from "../src/csv"
import * as ir from "../../../apps/web/lib/inventory/importRows"
import { encodeCode128B } from "../src/barcode/code128"
import { CAPABILITIES, CAPABILITY_KEYS, PERMISSION_GROUPS, STAFF_ROLES, homeRouteFor, hasBackOfficeAccess, resolvePermissions, type Capability } from "../src/permissions"
import { PLAN_MATRIX, effectivePlanCode, hasFeature, type Feature } from "../src/entitlements"
import { normalizeGTIN, parseBarcode } from "../src/barcode/parser"
import { scanFromSearchBox } from "../src/barcode/wedgeTiming"
import { EscPos, statusRequest, toPrinterText } from "../src/printing/escpos"
import { encodeReceipt, encodeTestPage, pairLine, receiptPreview, receiptRows, wrapText, type ReceiptDoc } from "../src/printing/receipt"
import { applyReceiptProfile, base64ToBytes, bytesToBase64, normalizeReceiptSettings, qrRaster, validQrUrl, type ReceiptProfile } from "../src/printing/receiptProfile"
import { isStatusByte, printerHealth, scannerHealth } from "../src/printing/status"
import { formatReceiptNumber, nextReceiptSeq, sanitizeDeviceCode } from "../src/sync/receipt"
import { buildSalePayload, cashCollectedCents, lineCents, type BuildSaleArgs, type CartLineInput, type PaymentInput } from "../src/sync/payload"
import { computeLock, lockMessage, type LockInput } from "../src/sync/lock"
import { anchorsAfterSync, observeClock, trustedNow, EMPTY_ANCHORS } from "../src/sync/clock"
import { afterPinAttempt, lockoutMinutesLeft } from "../src/sync/lockout"
import { reducePushResults, type PushResult } from "../src/sync/push-result"
import { checkDur, type DurInteractionRow } from "../src/dur"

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
  keMobileError: cases(
    ["0712345678", "0112345678", "+254712345678", "254 712 345 678", "712345678", "071234567", "07123456789",
      "0201234567", "+447911123456", "07a2345678", "", "   ", "25471234567", "+2547123456789", "0812345678"],
    (s) => ({ error: keMobileError(s), valid: isValidKeMobile(s) }),
  ),
})

// Permissions (roles → capabilities) and plans (features) gate every screen.
const allFeatures = [...new Set(Object.values(PLAN_MATRIX).flatMap((p) => [...p.features]))] as Feature[]
write("access", {
  capabilities: cases([null], () => [...CAPABILITY_KEYS]),
  // Labels for the Roles & permissions matrix (Android draws the same table).
  capabilityCatalog: cases([null], () => ({
    groups: [...PERMISSION_GROUPS],
    capabilities: CAPABILITY_KEYS.map((key) => {
      const d = CAPABILITIES[key] as { group: string; label: string; description: string; requires?: readonly string[]; addon?: string }
      return { key, group: d.group, label: d.label, description: d.description, requires: [...(d.requires ?? [])], addon: d.addon ?? null }
    }),
  })),
  resolvePermissions: cases([...STAFF_ROLES, "unknown", ""], (role) => resolvePermissions(role)),
  homeRouteFor: cases(
    [...STAFF_ROLES.map((r) => resolvePermissions(r)), [], ["pos.sell"], ["sales.view_all"], ["products.view", "pos.sell"]] as Capability[][],
    (perms) => ({ home: homeRouteFor(perms), backOffice: hasBackOfficeAccess(perms) }),
  ),
  hasFeature: cases(
    ["starter", "growth", "enterprise", null, "gold"].flatMap((plan) => [...allFeatures, "pos"].map((f) => [plan, f] as const)),
    ([plan, f]) => hasFeature(plan, f as Feature),
  ),
  effectivePlanCode: cases(
    [["trialing", "starter"], ["active", "enterprise"], ["active", null], ["past_due", "growth"], [null, "gold"], ["trialing", null]] as Array<[string | null, string | null]>,
    ([status, code]) => effectivePlanCode(status, code),
  ),
})

write("wedge", {
  scanFromSearchBox: cases(
    [["6001234567890", "6001234567890"], ["augmentin", "augmentin"], ["", "6001234567890"], ["", "(01)06001234567890"],
      ["0106123456789012\x1D10LOT", "0106123456789012\x1D10LOT"], ["12 34567", "12 34567"], ["", "PT12345678"], ["", "pt12345678"],
      ["abcdef", "abcdef"], ["", "1234567"], ["123456", "x 123456"]] as Array<[string, string]>,
    ([burst, value]) => scanFromSearchBox(burst, value),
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
      "010612345678901217271300",
      "010612345678901217270200",
      "\x1D0106123456789012",
      "1",
      "ABC",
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

// ── Receipts and ESC/POS (ADR-015). Bytes as lowercase hex. ────────────────────
const hex = (b: Uint8Array) => Array.from(b, (x) => x.toString(16).padStart(2, "0")).join("")
const op = (f: (e: EscPos) => void) => { const e = new EscPos(); f(e); return hex(e.bytes()) }

const SAMPLE: ReceiptDoc = {
  shopName: "Your Pharmacy", receiptNumber: "R-000123", dateText: "15/10/2026 14:05", cashier: "Jane",
  lines: [
    { name: "Paracetamol 500mg", qtyLabel: "20 tablets", totalCents: 4000 },
    { name: "Amoxicillin 500mg Capsules", qtyLabel: "21 capsules", totalCents: 21000, discountCents: 1000 },
  ],
  subtotalCents: 25000, discountCents: 1000, totalCents: 24000, paymentLabel: "Cash", paidCents: 50000, changeCents: 26000,
}
const FULL: ReceiptDoc = {
  ...SAMPLE, branchName: "Westlands", address: "Mpaka Rd, Nairobi", phone: "0712 345 678", email: "shop@example.co.ke",
  registration: "Licence No: PPB/123", kraPin: "P051234567X", headerLines: ["Open 24 hours", "Ask for our loyalty card"],
  customer: "Mary W.", mpesaReference: "SGH7K2L9QX", footerLines: ["Asante!", "Keep in a cool, dry place"],
}
const QTY_FIX: ReceiptDoc = {
  ...SAMPLE, lines: [{ name: "Augmentin 625mg Tablets", qtyLabel: "3 × Strip of 10", totalCents: 1234500, unitPriceCents: 411500 }],
  subtotalCents: 1234500, discountCents: 0, totalCents: 1234500, paidCents: 1234500, changeCents: 0,
}
const BIG: ReceiptDoc = { ...QTY_FIX, totalCents: 123456789, subtotalCents: 123456789, paidCents: null, changeCents: null, paymentLabel: "Card" }
const CREDIT: ReceiptDoc = { ...SAMPLE, paymentLabel: "On credit", owedCents: 24000, customerPhone: "+254712345678", paidCents: null, changeCents: 0 }
const NO_FOOTER: ReceiptDoc = { ...SAMPLE, footerLines: [] }
const LEGACY_FOOTER: ReceiptDoc = { ...SAMPLE, footer: "Karibu tena" }
const LOGO: ReceiptDoc = { ...SAMPLE, logoRaster: { width: 16, height: 50, data: bytesToBase64(new Uint8Array(100).map((_, i) => (i * 37) & 0xff)) } }
const WIDE_LOGO: ReceiptDoc = { ...SAMPLE, logoRaster: { width: 600, height: 1, data: bytesToBase64(new Uint8Array(75)) } }
const UNICODE: ReceiptDoc = { ...SAMPLE, shopName: "Café Afya – Ñandú", lines: [{ name: "Vitamin D 1000 IU • 30 caps ½", qtyLabel: "2 × Bottle", totalCents: 99900 }] }
const DOCS: Record<string, ReceiptDoc> = { SAMPLE, FULL, QTY_FIX, BIG, CREDIT, NO_FOOTER, LEGACY_FOOTER, LOGO, WIDE_LOGO, UNICODE }

const profile: ReceiptProfile = {
  org: { name: "Afya Bora Ltd", registration_number: "PPB/987", phone: "0700 000 000", email: "afya@example.com", address: "Moi Ave" },
  settings: normalizeReceiptSettings({ display_name: "Afya Bora", kra_pin: "p0512", header_lines: ["Open daily"], footer_lines: ["Asante"], show_email: true, qr_url: "https://wa.me/254712345678", qr_caption: "Chat with us" }),
}

write("printing", {
  toPrinterText: cases(
    ["2 × Strip – Café ’s • 5°", "药", "½ tab", "€5 £3 © ® ™", "a\u00a0b", "a\u2009b", "ﬁne", "x²", "💊 pills", "a\tb", "a\nb", "Ñandú", "…", "µg"],
    (s) => toPrinterText(s),
  ),
  wrapText: cases(
    [["Supercalifragilistic", 8], ["a b c", 1], ["", 5], ["  spaced   words ", 10], ["abcdefgh", 4], ["line\nbreak", 20], ["Paracetamol 500mg Tablets BP", 32]] as Array<[string, number]>,
    ([s, w]) => wrapText(s, w),
  ),
  pairLine: cases(
    [["Receipt", "R-1", 32], ["A very long label that will not fit at all", "KES 1,000.00", 32], ["x", "a right side longer than the width!", 20],
      ["abc", "def", 7], ["", "KES 5.00", 16], ["Café ½", "KES 1.00", 16]] as Array<[string, string, number]>,
    ([l, r, w]) => pairLine(l, r, w),
  ),
  ops: cases(
    ["init", "size09", "size22", "size1614", "feedNeg", "feed300", "alignL", "alignC", "alignR", "bold", "raster", "rasterShort", "drawer", "cut", "status1", "status4"],
    (k) => ({
      init: () => op((e) => e.init()), size09: () => op((e) => e.size(0, 9)), size22: () => op((e) => e.size(2, 2)),
      size1614: () => op((e) => e.size(1.6, 1.4)), feedNeg: () => op((e) => e.feed(-1)), feed300: () => op((e) => e.feed(300)),
      alignL: () => op((e) => e.align("left")), alignC: () => op((e) => e.align("center")), alignR: () => op((e) => e.align("right")),
      bold: () => op((e) => { e.bold(true); e.bold(false) }),
      raster: () => op((e) => e.raster(9, 50, new Uint8Array(100).map((_, i) => i & 0xff))),
      rasterShort: () => op((e) => e.raster(16, 3, new Uint8Array([1, 2, 3]))),
      drawer: () => op((e) => e.openDrawer()), cut: () => op((e) => e.cut()),
      status1: () => hex(statusRequest(1)), status4: () => hex(statusRequest(4)),
    } as Record<string, () => string>)[k]!(),
  ),
  receiptRows: cases(
    Object.keys(DOCS).flatMap((d) => (["58mm", "80mm"] as const).map((p) => [d, p] as const)),
    ([d, p]) => receiptRows(DOCS[d]!, p).map((r) => ({ text: r.text, align: r.align ?? "left", bold: !!r.bold, big: !!r.big })),
  ),
  receiptPreview: cases(
    Object.keys(DOCS).flatMap((d) => (["58mm", "80mm"] as const).map((p) => [d, p] as const)),
    ([d, p]) => receiptPreview(DOCS[d]!, p),
  ),
  encodeReceipt: cases(
    [
      ...Object.keys(DOCS).flatMap((d) => (["58mm", "80mm"] as const).map((p) => ({ doc: d, paper: p }))),
      { doc: "SAMPLE", paper: "58mm", openDrawer: true, copies: 2 }, { doc: "SAMPLE", paper: "80mm", cut: false },
      { doc: "SAMPLE", paper: "58mm", copies: 0 }, { doc: "SAMPLE", paper: "58mm", copies: 5 }, { doc: "SAMPLE", paper: "58mm", copies: 1.6 },
    ] as Array<{ doc: string; paper: "58mm" | "80mm"; openDrawer?: boolean; cut?: boolean; copies?: number }>,
    (o) => hex(encodeReceipt(DOCS[o.doc]!, { paper: o.paper, openDrawer: o.openDrawer, cut: o.cut, copies: o.copies })),
  ),
  encodeTestPage: cases(
    [["58mm", "XP-58 (Bluetooth)", "Afya"], ["80mm", "Kitchen (Network)", null]] as Array<["58mm" | "80mm", string, string | null]>,
    ([paper, printerName, shopName]) => hex(encodeTestPage({ paper, printerName, shopName, when: "15/10/2026 14:05" })),
  ),
  qrRaster: cases(
    [["https://wa.me/254712345678", 384, 4], ["tel:+254712345678", 576, 5], ["https://example.com/" + "a".repeat(280), 384, 4]] as Array<[string, number, number]>,
    ([d, dots, m]) => { const q = qrRaster(d, dots, m); return { width: q.width, height: q.height } },
  ),
  docs: cases(Object.keys(DOCS), (d) => DOCS[d]),
  applyReceiptProfile: cases(
    (() => {
      const base: ReceiptDoc = { ...SAMPLE, shopName: "Westlands", branchName: "Westlands", lines: SAMPLE.lines.map((l) => ({ ...l, unitPriceCents: 200 })) }
      const off: ReceiptProfile = { ...profile, settings: { ...profile.settings, show_branch: false, show_address: false, show_phone: false, show_cashier: false, show_customer: false, show_unit_price: false, show_licence: false, print_logo: false } }
      return [
        { doc: base, profile: null, branch: null },
        { doc: base, profile, branch: { name: "Westlands", address: "Waiyaki Way", phone: "0711 111 111" } },
        { doc: base, profile: { ...profile, settings: { ...profile.settings, display_name: "westlands " } }, branch: { name: "Westlands" } },
        { doc: { ...base, customer: "Mary" }, profile: off, branch: { name: "Westlands", address: "Waiyaki Way" } },
      ]
    })(),
    (c) => receiptPreview(applyReceiptProfile(c.doc, c.profile as ReceiptProfile | null, c.branch ?? undefined), "80mm"),
  ),
  normalizeReceiptSettings: cases(
    [null, {}, { display_name: "  Afya   Bora  ", header_lines: ["a", "", "b", "c"], footer_lines: [], kra_pin: " p05 ", qr_url: "javascript:alert(1)", logo: { data_url: "x" } },
      { footer_lines: ["x", "y", "z", "w"], show_email: "yes", qr_url: "TEL:+254700000000", qr_caption: "Call" }],
    (raw) => normalizeReceiptSettings(raw),
  ),
  validQrUrl: cases(["https://x.co/a", "tel:+254700000000", "javascript:alert(1)", "http://a b", "", "ftp://x"], (u) => validQrUrl(u)),
  base64: cases(["", "AAEC/w==", "AA$$", "QUJD"], (s) => ({ hex: hex(base64ToBytes(s)), back: bytesToBase64(base64ToBytes(s)) })),
  isStatusByte: cases([0x12, 0x16, 0x1e, 0x00, 0xff, 0x13, 0x32], (b) => isStatusByte(b)),
  printerHealth: cases(
    [{ configured: false }, { configured: true, r: null }, { configured: true, r: { reachable: false, error: "No route" } },
      { configured: true, r: { reachable: true, printer: 0x12, offline: 0x12 | 0x20, paper: 0x12 } },
      { configured: true, r: { reachable: true, printer: 0x12, offline: 0x12 | 0x04 } },
      { configured: true, r: { reachable: true, printer: 0x12 | 0x08 } },
      { configured: true, r: { reachable: true, printer: 0x12, paper: 0x12 | 0x0c } },
      { configured: true, r: { reachable: true } },
      { configured: true, r: { reachable: true, printer: 0x12, offline: 0x12, paper: 0x12 } },
      { configured: true, r: { reachable: true, paper: 0x12 | 0x60 } }] as Array<{ configured: boolean; r?: Parameters<typeof printerHealth>[0] }>,
    (c) => printerHealth(c.r === undefined ? null : c.r, c.configured),
  ),
  scannerHealth: cases(
    [{ connected: true, name: "Netum" }, { connected: false, name: "Netum" }, { lastScanAt: 1_000_000 - 5 * 60_000 }, { lastScanAt: 1_000_000 - 45 * 60_000 },
      { lastScanAt: 1_000_000 - 30 * 3_600_000 }, { lastScanAt: 1_000_000 - 20_000 }, {}],
    (s) => scannerHealth({ ...s, now: 1_000_000 }),
  ),
  receiptNumber: cases(
    [["d01", Date.UTC(2026, 9, 11, 20, 59, 59), 7], ["d01", Date.UTC(2026, 9, 11, 21, 0, 0), 7], ["  a!", 0, 1], ["TILL-NUMBER-9", Date.UTC(2026, 0, 1), 123456], ["X1", 0, 0]] as Array<[string, number, number]>,
    ([c, t, n]) => formatReceiptNumber(c, t, n),
  ),
  sanitizeDeviceCode: cases(["d01", "  a!", "Till-number-9", "", "ÄB12"], (c) => sanitizeDeviceCode(c)),
  nextReceiptSeq: cases(
    [[null, "261012"], [{ dateKey: "261012", lastSeq: 7 }, "261012"], [{ dateKey: "261011", lastSeq: 7 }, "261012"]] as Array<[{ dateKey: string; lastSeq: number } | null, string]>,
    ([p, d]) => nextReceiptSeq(p, d),
  ),
})

// ── Offline sync rules (ADR-022 Phase 2) ──────────────────────────────────────
const L = (o: Partial<CartLineInput> & { quantity: number; unitPriceCents: number }): CartLineInput => ({
  productId: "11111111-1111-4111-8111-111111111111", productName: "Paracetamol", productStrength: "500mg", baseUnit: "tablet",
  discountPercent: 0, isControlled: false, sellUnit: null, ...o,
})
const PACK = { packSizeId: "22222222-2222-4222-8222-222222222222", unitCount: 10, packPriceCents: 1150 }
const CARTS: Record<string, CartLineInput[]> = {
  simple: [L({ quantity: 3, unitPriceCents: 550 })],
  discount: [L({ quantity: 7, unitPriceCents: 333, discountPercent: 12.5 }), L({ productName: "ORS", productStrength: null, quantity: 1, unitPriceCents: 4999, discountPercent: 5, isControlled: true })],
  pack: [L({ quantity: 30, unitPriceCents: 120, sellUnit: PACK })],
  badPack: [L({ quantity: 15, unitPriceCents: 120, sellUnit: PACK })],
  badQty: [L({ quantity: 0, unitPriceCents: 100 })],
  badDiscount: [L({ quantity: 1, unitPriceCents: 100, discountPercent: 101 })],
  empty: [],
}
const PAYMENTS: Record<string, PaymentInput> = {
  cash: { method: "cash", tenderedCents: 100000 }, cashShort: { method: "cash", tenderedCents: 1 },
  mpesa: { method: "mpesa", reference: "  SGH7K2L9QX ", verified: false }, mpesaNoRef: { method: "mpesa", reference: "  ", verified: true },
  card: { method: "card", reference: " 1234 " }, cardNone: { method: "card", reference: null },
  credit: { method: "credit", customerName: "  Mary Wanjiku ", customerPhone: "0712 345 678" }, creditBadPhone: { method: "credit", customerName: "Mary", customerPhone: "07123" },
  creditNoName: { method: "credit", customerName: " M ", customerPhone: "0712345678" },
}
function args(cart: string, payment: PaymentInput, extra: Partial<BuildSaleArgs> = {}): BuildSaleArgs {
  return { clientId: "33333333-3333-4333-8333-333333333333", receiptNumber: "D01-261204-0007", cashierId: "user_1", shiftClientId: "sh-abc12345",
    soldAtMs: Date.UTC(2026, 11, 4, 9, 30, 15, 123), lines: CARTS[cart]!, payment, ...extra }
}
const saleCases: Array<{ cart: string; payment: string; split?: [number, number]; discountCents?: number; override?: string | null; customer?: [string, string] }> = [
  ...Object.keys(CARTS).flatMap((cart) => ["cash", "mpesa", "card", "credit"].map((payment) => ({ cart, payment }))),
  { cart: "simple", payment: "cashShort" }, { cart: "simple", payment: "mpesaNoRef" }, { cart: "simple", payment: "cardNone" },
  { cart: "simple", payment: "creditBadPhone" }, { cart: "simple", payment: "creditNoName" },
  { cart: "simple", payment: "split", split: [1000, 650] }, { cart: "simple", payment: "split", split: [1000, 651] }, { cart: "simple", payment: "split", split: [1000, 600] },
  { cart: "discount", payment: "cash", discountCents: 100 }, { cart: "simple", payment: "cash", discountCents: 99999 },
  { cart: "simple", payment: "cash", override: "ov-xyz12345", customer: ["Jane", "0700000000"] },
]
const payOf = (c: (typeof saleCases)[number]): PaymentInput =>
  c.payment === "split" ? { method: "split", cashCents: c.split![0], mpesaCents: c.split![1], reference: " QX1 ", verified: true } : PAYMENTS[c.payment]!

write("sync", {
  carts: cases(Object.keys(CARTS), (k) => CARTS[k]),
  payments: cases(Object.keys(PAYMENTS), (k) => PAYMENTS[k]),
  lineCents: cases(Object.values(CARTS).flat(), (l) => lineCents(l)),
  buildSalePayload: cases(saleCases, (c) => buildSalePayload(args(c.cart, payOf(c), {
    discountCents: c.discountCents, overrideClientId: c.override, customerName: c.customer?.[0], customerPhone: c.customer?.[1] }))),
  cashCollected: cases([["cash", 1650], ["mpesa", 1650], ["split", 1650]] as Array<[string, number]>,
    ([m, t]) => cashCollectedCents(m === "split" ? { method: "split", cashCents: 1000, mpesaCents: 650, reference: null, verified: true } : PAYMENTS[m]!, t)),
  computeLock: cases(
    (() => {
      const D = Date.UTC(2026, 11, 4, 21, 0, 0)
      const ov = { client_id: "ov-1", manager_id: "m1", manager_name: "Ann", at: D + 3600_000, until: D + 12 * 3600_000, deadline: D }
      const b: LockInput = { now: D - 4 * 3600_000, registered: true, revoked: false, clockTampered: false, deadline: D, override: null }
      return [
        { ...b, registered: false }, { ...b, revoked: true }, { ...b, clockTampered: true }, { ...b, deadline: null }, b,
        { ...b, now: D - 3 * 3600_000 }, { ...b, now: D - 1 }, { ...b, now: D }, { ...b, now: D + 11 * 3600_000 }, { ...b, now: D + 12 * 3600_000 },
        { ...b, now: D + 2 * 3600_000, override: ov }, { ...b, now: D + 12 * 3600_000, override: ov }, { ...b, now: D + 2 * 3600_000, override: { ...ov, deadline: D - 86400_000 } },
      ]
    })(),
    (i) => computeLock(i),
  ),
  lockMessage: cases(["unregistered", "revoked", "clock_changed", "never_synced", "deadline", "override_expired"] as const, (r) => lockMessage(r)),
  clock: cases(
    [{ op: "observe", a: EMPTY_ANCHORS, now: 1000 }, { op: "observe", a: { ...EMPTY_ANCHORS, lastSeenDeviceTime: 1_000_000 }, now: 1_000_000 - 300_000 },
      { op: "observe", a: { ...EMPTY_ANCHORS, lastSeenDeviceTime: 1_000_000 }, now: 1_000_000 - 300_001 },
      { op: "observe", a: { ...EMPTY_ANCHORS, lastSeenDeviceTime: 1_000_000, tampered: true }, now: 2_000_000 },
      { op: "after", server: 5_000_000, device: 4_000_000 }, { op: "trusted", a: anchorsAfterSync(5_000_000, 4_000_000), now: 4_060_000 },
      { op: "trusted", a: EMPTY_ANCHORS, now: 123 }] as Array<{ op: string; a?: typeof EMPTY_ANCHORS; now?: number; server?: number; device?: number }>,
    (c) => c.op === "observe" ? observeClock(c.a!, c.now!) : c.op === "after" ? anchorsAfterSync(c.server!, c.device!) : trustedNow(c.a!, c.now!),
  ),
  lockout: cases(
    [{ s: { failedAttempts: 0, lockedUntil: null }, ok: false }, { s: { failedAttempts: 4, lockedUntil: null }, ok: false },
      { s: { failedAttempts: 5, lockedUntil: 500 }, ok: false }, { s: { failedAttempts: 5, lockedUntil: 2_000_000 }, ok: false },
      { s: { failedAttempts: 3, lockedUntil: null }, ok: true }],
    (c) => ({ next: afterPinAttempt(c.s, c.ok, 1_000_000), minutesLeft: lockoutMinutesLeft(c.s, 1_000_000) }),
  ),
  reducePushResults: cases(
    [
      { batch: [{ seq: 1, client_id: "a" }, { seq: 2, client_id: "b" }], results: [{ client_id: "a", status: "synced", server_id: "s1", flags: ["oversell"] }, { client_id: "b", status: "duplicate", server_id: null }] },
      { batch: [{ seq: 1, client_id: "a" }, { seq: 2, client_id: "b" }, { seq: 3, client_id: "c" }], results: [{ client_id: "a", status: "retry", code: "shift_unknown", message: "x" }, { client_id: "b", status: "rejected", code: "invalid", message: "bad" }, { client_id: "c", status: "retry", code: "server_error", message: "y" }] },
      { batch: [{ seq: 1, client_id: "sh-1" }, { seq: 2, client_id: "sh-1" }], results: [{ client_id: "sh-1", status: "synced", server_id: "s" }, { client_id: "sh-1", status: "duplicate", server_id: "s" }] },
      { batch: [{ seq: 1, client_id: "a" }, { seq: 2, client_id: "b" }], results: [{ client_id: "b", status: "synced", server_id: "sb" }] },
      { batch: [{ seq: 1, client_id: "a" }], results: [{ client_id: "a", status: "weird" } as unknown as PushResult] },
    ] as Array<{ batch: { seq: number; client_id: string }[]; results: PushResult[] }>,
    (c) => reducePushResults(c.batch, c.results),
  ),
})

// ── Drug utilisation review ───────────────────────────────────────────────────
const DUR_ROWS: DurInteractionRow[] = [
  { drugA: "Warfarin", drugB: "Aspirin", severity: "severe", note: "bleeding risk" },
  { drugA: "aspirin", drugB: "warfarin", severity: "severe", note: "dup row" },
  { drugA: "Ciprofloxacin", drugB: "Antacid", severity: "moderate", note: null },
  { drugA: "Metformin", drugB: "Alcohol", severity: "mild", note: "lactic acidosis" },
]
write("dur", {
  checkDur: cases(
    [
      { new: ["Amoxicillin 500mg caps"], allergies: "Penicillin", active: [] },
      { new: ["Augmentin 625"], allergies: "penicillin; sulfa", active: [] },
      { new: ["Septrin"], allergies: "sulfa", active: [] },
      { new: ["Brufen 400mg"], allergies: "NSAIDs, dust", active: [] },
      { new: ["Warfarin 5mg"], allergies: null, active: ["Aspirin 75mg"] },
      { new: ["Ciprofloxacin 500"], allergies: "", active: ["Ciprofloxacin 250mg"] },
      { new: ["Paracetamol", "Paracetamol 1g"], allergies: "none", active: [] },
      { new: [], allergies: "penicillin", active: ["Warfarin"] },
      { new: ["Metformin"], allergies: "met", active: ["Alcohol"] },
      { new: ["ORS 1", "  "], allergies: "x/y\nz", active: [] },
    ],
    (c) => checkDur(c.new, c.allergies, c.active, DUR_ROWS),
  ),
  rows: cases([null], () => DUR_ROWS),
})

// Report CSV exports (shared by web, 1.x and the native app's share sheet).
write("csv", {
  toCSV: cases(
    [
      { headers: ["Product", "Quantity", "Revenue (KES)"], rows: [["Panadol 500mg", 12, 360], ["Amoxil, 250mg", 3, 450.5]] },
      { headers: ["Note"], rows: [['He said "two"'], ["line one\nline two"], [""], ["-5"], ["=SUM(A1)"]] },
      { headers: ["A", "B"], rows: [] },
      { headers: ["Comma,head", "Quote\"head"], rows: [[0, -1.25]] },
    ],
    ({ headers, rows }) => toCSV(headers, rows as (string | number)[][]),
  ),
})

// Code 128 (set B) for shelf/product labels.
write("code128", {
  encode: cases(["PTMD3K9Z1AB2", "6164001234567", "A", "Panadol 500mg", "~ok!", "", "café"], (t) => encodeCode128B(t)),
})

// Bulk import (web apps/web/lib/inventory/importRows.ts): column guessing and
// value cleaning for messy pharmacy spreadsheets, shared with the native app.
{
  const headers = [
    "Name", "Product Name", "ITEM DESCRIPTION", "Generic", "Brand Name", "Mfr", "Barcode", "EAN", "Item Code", "Strength", "Form", "UoM",
    "Department", "Sub Category", "Pack", "Pack Size", "Units per pack", "Cost", "Buying Price (KES)", "Pack cost", "Selling price", "Retail Price",
    "Price per box", "Selling price per pack", "Reorder", "Min stock", "Supplier", "Vendor name", "Controlled?", "POM", "Rx only", "Qty", "Stock on hand",
    "Batch No.", "Lot", "Expiry", "Exp. Date", "Best before", "Notes", "PPB Reg No", "", "   ", "Something else", "Strip price", "carton cost price",
  ]
  const numbers: unknown[] = [12, 12.5, "1,200.50", "KES 1,200", "Ksh. 45/=", "KSHS 3", " 7 ", "abc", "", null, "-3.5", "1e3", "12.50 per tab", "007", 0, "0.10"]
  const dates: unknown[] = [
    "2027-03-31", "2027/3/1", "31/03/2027", "1/4/27", "03/2027", "2027-03", "3-27", "Mar-27", "MAR 2027", "15 Mar 2027", "March 2027",
    "15-mar-27", "Feb 2028", "2/2028", 46000, 45000.6, "46000", 12, "31/02/2027", "13/2027", "1999-01-01", "", null, "next year", "Sept 2027",
  ]
  const sheetHeaders = ["Item", "Generic", "Pack size", "Price per box", "Cost price per pack", "Qty", "Expiry", "Batch", "Controlled?"]
  const sheetRows: unknown[][] = [
    ["Panadol 500mg", "Paracetamol", 10, "KES 50", "30", 20, "Mar-27", "B1", "no"],
    ["Amoxil", "", 1, 120, "", 0, "", "", ""],
    ["", "", "", "", "", "", "", "", ""],
    ["Brufen", "Ibuprofen", "", "", 5, "3", "garbage", "B2", "yes"],
    ["No price", "", 12, "", "", 5, "", "", ""],
    ["Pack+unit", "", 10, 100, 60, 1, "2027-01-15", "B3", ""],
  ]
  write("importRows", {
    guessField: cases(headers, (h) => ir.guessField(h)),
    autoMapping: cases([headers.slice(0, 12), ["Generic name", "Price", "Qty"], ["Drug", "Generic", "SP"], [], sheetHeaders], (h) => ir.autoMapping(h)),
    cleanNumber: cases(numbers, (v) => ir.cleanNumber(v)),
    cleanDate: cases(dates, (v) => ir.cleanDate(v)),
    toImportRows: cases(
      [
        { headers: sheetHeaders, rows: sheetRows, hasBranch: true },
        { headers: sheetHeaders, rows: sheetRows, hasBranch: false },
        { headers: ["Name", "Selling price", "Selling price per pack", "Units per pack", "Cost price"], rows: [["A", 10, 90, 10, 15], ["B", 5, 40, 1, 1]], hasBranch: true },
      ],
      ({ headers: h, rows, hasBranch }) => ir.toImportRows(h, rows, ir.autoMapping(h), { hasBranch }),
    ),
  })
}
