// Smoke test against real Postgres under RLS: a till uploads a sale whose
// receipt number another sale already holds. It must be kept (suffixed) and
// flagged — never answered "duplicate" (which made the till drop it).
// Run from apps/web with the dev database up (make up; make db-migrate):
//   npx tsx lib/sync/__tests__/receipt-clash.smoke.mts
process.env.DATABASE_URL ||= "postgres://app_owner:app_owner@localhost:55432/pharmatrack"
process.env.DATABASE_AUTHENTICATED_URL ||= "postgres://app_authenticated:app_authenticated@localhost:55432/pharmatrack"

import { randomUUID } from "node:crypto"
import { eq } from "drizzle-orm"
const db = await import("@pharmatrack/db")
const { processPush } = await import("../push")
const { dbAdmin, organization, branch, product, product_batch, user, staff_profile, device, sale, sync_issue } = db

const admin = dbAdmin()
const ORG = `clash-org-${Date.now()}`
let pass = 0, fail = 0
const ok = (c: boolean, m: string) => { c ? (pass++, console.log(`  PASS ${m}`)) : (fail++, console.error(`  FAIL ${m}`)) }

await admin.insert(organization).values({ id: ORG, name: "Clash Pharmacy", slug: ORG, createdAt: new Date() })
const [br] = await admin.insert(branch).values({ organization_id: ORG, name: "Main" }).returning()
const userId = `clash-user-${Date.now()}`
await admin.insert(user).values({ id: userId, name: "Mary", email: `${userId}@example.test` })
await admin.insert(staff_profile).values({ user_id: userId, organization_id: ORG, role: "cashier", branch_id: br!.id, is_active: true })
const [prod] = await admin.insert(product).values({
  organization_id: ORG, name: "Panadol", base_unit: "tablet", units_per_pack: 1, selling_price: "10.00", cost_price: "4.00", is_active: true,
}).returning()
await admin.insert(product_batch).values({ organization_id: ORG, product_id: prod!.id, branch_id: br!.id, batch_number: "B1", expiry_date: "2028-01-01", quantity_received: 50, quantity_remaining: 50 })
const [dev] = await admin.insert(device).values({ organization_id: ORG, branch_id: br!.id, name: "Front till", device_code: "D9", token_hash: randomUUID() }).returning()
const ctx = { device: dev!, organizationId: ORG, branchId: br!.id, tenant: { organizationId: ORG, role: "device", branchId: br!.id, branchLocked: true } }

const saleItem = (clientId: string, qty: number) => ({
  type: "sale", client_id: clientId, receipt_number: "D9-261207-0001", cashier_id: userId, shift_client_id: null,
  sold_at: new Date().toISOString(), discount_amount: 0, total_amount: qty * 10, payment_method: "cash", amount_tendered: qty * 10, change_given: 0,
  items: [{ product_id: prod!.id, product_name: "Panadol", product_strength: null, base_unit: "tablet", quantity: qty, unit_price: 10, line_total: qty * 10 }],
})

try {
  const a = randomUUID(), b = randomUUID(), c = randomUUID()
  const [ra] = await processPush(ctx as never, [saleItem(a, 2)])
  ok(ra?.status === "synced", `first sale synced (${ra?.status})`)

  const [rb] = await processPush(ctx as never, [saleItem(b, 3)])
  ok(rb?.status === "synced", `different sale, same receipt number → synced, not duplicate (${rb?.status})`)
  ok(!!rb && "flags" in rb && (rb.flags ?? []).includes("receipt_renumbered"), "flagged receipt_renumbered")
  const [sb] = await admin.select().from(sale).where(eq(sale.offline_reference, b))
  ok(sb?.receipt_number === "D9-261207-0001-2", `kept as ${sb?.receipt_number}`)
  ok(sb?.total_amount === "30.00", "with its own total")
  const issues = await admin.select().from(sync_issue).where(eq(sync_issue.organization_id, ORG))
  const clash = issues.find((i) => i.kind === "receipt_clash")
  ok(!!clash && clash.sale_id === sb?.id, "receipt_clash issue points at the kept sale")

  const [again] = await processPush(ctx as never, [saleItem(a, 2)])
  ok(again?.status === "duplicate" && "server_id" in again && !!again.server_id, `re-upload of the first sale → duplicate with its id (${again?.status})`)

  const [rc] = await processPush(ctx as never, [saleItem(c, 1)])
  const [sc] = await admin.select().from(sale).where(eq(sale.offline_reference, c))
  ok(rc?.status === "synced" && sc?.receipt_number === "D9-261207-0001-3", `third clash → ${sc?.receipt_number}`)

  const [batch] = await admin.select().from(product_batch).where(eq(product_batch.product_id, prod!.id))
  ok(batch?.quantity_remaining === 44, `stock taken for all three sales (50 → ${batch?.quantity_remaining})`)
} finally {
  await admin.delete(organization).where(eq(organization.id, ORG))
  await admin.delete(user).where(eq(user.id, userId))
}
console.log(`\n${pass} passed, ${fail} failed`)
process.exit(fail ? 1 : 0)
