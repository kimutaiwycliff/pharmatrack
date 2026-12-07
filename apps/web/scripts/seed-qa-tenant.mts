// Local QA pharmacy for device testing (docs/android-testing.md) against a
// local server — never production. Creates it the way the operator console
// does (provisionTenant), then a cashier with a PIN and a few products with
// stock. Test credentials are generated here and written to .qa-tenant.json
// (git-ignored); nothing is emailed (run the server with RESEND_API_KEY empty).
// Run from apps/web:  ../../packages/db/node_modules/.bin/tsx --env-file=.env scripts/seed-qa-tenant.mts
import { randomBytes, randomInt, randomUUID } from "node:crypto"
import { existsSync, writeFileSync } from "node:fs"
import { eq } from "drizzle-orm"

const OUT = ".qa-tenant.json"
if (!/localhost|127\.0\.0\.1/.test(process.env.DATABASE_URL ?? "")) throw new Error("Refusing to seed: DATABASE_URL is not a local database")
if (existsSync(OUT)) { console.log(`${OUT} already exists — QA pharmacy is set up. Delete the file (and the org) to recreate.`); process.exit(0) }

const { dbAdmin, user, member, staff_profile, product, product_batch, product_pack_size } = await import("@pharmatrack/db")
const { provisionTenant } = await import("../lib/provisioning")
const { auth } = await import("../lib/auth/server")
const { hashPin } = await import("../lib/auth/pin")

const db = dbAdmin()
const WEAK = new Set(["0000", "1111", "2222", "3333", "4444", "5555", "6666", "7777", "8888", "9999", "1234", "2345", "3456", "4567", "5678", "6789", "0123", "9876", "8765", "7654", "6543", "5432", "4321", "3210"])
const pin = () => { for (;;) { const p = String(randomInt(0, 10000)).padStart(4, "0"); if (!WEAK.has(p)) return p } }
const password = () => randomBytes(12).toString("base64url")

const owner = { email: "qa-owner@pharmatrack.test", name: "QA Owner", password: password(), phone: "+254700000101", pin: pin() }
const cashier = { email: "qa-cashier@pharmatrack.test", name: "QA Cashier", password: password(), phone: "+254700000102", pin: pin() }

const res = await provisionTenant({
  pharmacyName: "QA Pharmacy (Android test)", ownerEmail: owner.email, ownerName: owner.name, ownerPassword: owner.password,
  branchName: "Main", planCode: "growth", trialDays: 30, grant: { source: "operator", ip: "127.0.0.1", userAgent: "seed-qa-tenant" },
})
const ORG = res.organizationId
const BRANCH = res.branchId ?? (() => { throw new Error("Provisioning returned no branch") })()
await db.update(user).set({ emailVerified: true }).where(eq(user.id, res.ownerId))
await db.update(staff_profile).set({ phone: owner.phone, pin_hash: await hashPin(owner.pin) }).where(eq(staff_profile.user_id, res.ownerId))

const c = await auth.api.signUpEmail({ body: { email: cashier.email, password: cashier.password, name: cashier.name } })
await db.update(user).set({ emailVerified: true }).where(eq(user.id, c.user.id))
await db.insert(member).values({ id: randomUUID(), organizationId: ORG, userId: c.user.id, role: "cashier" })
await db.insert(staff_profile).values({ user_id: c.user.id, organization_id: ORG, role: "cashier", branch_id: BRANCH, phone: cashier.phone, pin_hash: await hashPin(cashier.pin), is_active: true })

// A small shelf: plain OTC, a strip product with a pack size, Rx, controlled, low stock, expiring.
const soon = new Date(Date.now() + 40 * 86_400_000).toISOString().slice(0, 10)
const items = [
  { name: "Paracetamol", brand_name: "Panadol", strength: "500mg", dosage_form: "Tablet", base_unit: "tablet", price: "5.00", cost: "2.00", gtin: "6001067021025", qty: 200, rx: false, ctl: false, pack: { label: "Strip of 10", units: 10, price: "45.00" } },
  { name: "Amoxicillin", brand_name: "Amoxil", strength: "250mg", dosage_form: "Capsule", base_unit: "capsule", price: "10.00", cost: "4.00", gtin: null, qty: 100, rx: true, ctl: false },
  { name: "Ibuprofen", brand_name: "Brufen", strength: "400mg", dosage_form: "Tablet", base_unit: "tablet", price: "8.00", cost: "3.00", gtin: null, qty: 5, rx: false, ctl: false },
  { name: "Diazepam", brand_name: "Valium", strength: "5mg", dosage_form: "Tablet", base_unit: "tablet", price: "12.00", cost: "5.00", gtin: null, qty: 50, rx: true, ctl: true },
  { name: "ORS Sachet", brand_name: null, strength: null, dosage_form: "Powder", base_unit: "sachet", price: "30.00", cost: "15.00", gtin: null, qty: 40, rx: false, ctl: false, expiry: soon },
  { name: "Cetirizine", brand_name: "Zyrtec", strength: "10mg", dosage_form: "Tablet", base_unit: "tablet", price: "6.00", cost: "2.50", gtin: null, qty: 0, rx: false, ctl: false },
]
for (const [i, it] of items.entries()) {
  const [p] = await db.insert(product).values({
    organization_id: ORG, name: it.name, brand_name: it.brand_name, strength: it.strength, dosage_form: it.dosage_form, base_unit: it.base_unit,
    units_per_pack: 1, selling_price: it.price, cost_price: it.cost, reorder_level: 10, is_controlled: it.ctl, requires_prescription: it.rx,
    is_active: true, gtin: it.gtin, barcode_raw: `PTQA${String(i + 1).padStart(4, "0")}`,
  }).returning({ id: product.id })
  if (it.qty > 0) await db.insert(product_batch).values({
    organization_id: ORG, product_id: p!.id, branch_id: BRANCH, batch_number: `QA-B${i + 1}`, expiry_date: it.expiry ?? "2028-06-30",
    quantity_received: it.qty, quantity_remaining: it.qty, cost_price: it.cost,
  })
  if (it.pack) await db.insert(product_pack_size).values({ product_id: p!.id, label: it.pack.label, unit_count: it.pack.units, selling_price: it.pack.price, barcode: `PTQA${String(i + 1).padStart(4, "0")}P` })
}

writeFileSync(OUT, JSON.stringify({ server: "http://localhost:3100", organizationId: ORG, branchId: BRANCH, owner, cashier }, null, 2) + "\n", { mode: 0o600 })
console.log(`QA pharmacy ${ORG} created with ${items.length} products; test sign-ins in apps/web/${OUT}`)
process.exit(0)
