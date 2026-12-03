// Two-org RLS isolation suite (CLAUDE.md §2.1 / §2.8 — must be green to merge).
// Seeds two orgs as app_owner, then asserts via withTenant() that each org sees
// ONLY its own rows on every tenant table, and cross-tenant writes are blocked.
//
// Run against a live stack:  make up && make test-rls
process.env.DATABASE_URL ||= "postgres://app_owner:app_owner@localhost:55432/pharmatrack"
process.env.DATABASE_AUTHENTICATED_URL ||= "postgres://app_authenticated:app_authenticated@localhost:55432/pharmatrack"

import { eq } from "drizzle-orm"
const { dbAdmin, withTenant } = await import("../src/client.ts")
const s: any = await import("../src/schema/index.ts")

const T1 = "rls-test-org-1", T2 = "rls-test-org-2"
let failures = 0
const ok = (m: string) => console.log("  \x1b[32mPASS\x1b[0m " + m)
const bad = (m: string) => { failures++; console.log("  \x1b[31mFAIL\x1b[0m " + m) }

const admin = dbAdmin()

async function cleanup() {
  // Children/refs first; orgs cascade most, but be explicit for re-runs.
  for (const orgId of [T1, T2]) {
    // trial_grant has no FK to organization (survives purge) — delete explicitly.
    await admin.delete(s.trial_grant).where(eq(s.trial_grant.organization_id, orgId))
    // closed_tenant has no FK either (the record outlives the purge).
    await admin.delete(s.closed_tenant).where(eq(s.closed_tenant.organization_id, orgId))
    await admin.delete(s.trial_extension_request).where(eq(s.trial_extension_request.organization_id, orgId))
    await admin.delete(s.sync_issue).where(eq(s.sync_issue.organization_id, orgId))
    await admin.delete(s.device_request).where(eq(s.device_request.organization_id, orgId))
    await admin.delete(s.device).where(eq(s.device.organization_id, orgId))
    await admin.delete(s.stock_count).where(eq(s.stock_count.organization_id, orgId))
    await admin.delete(s.credit_entry).where(eq(s.credit_entry.organization_id, orgId))
    await admin.delete(s.supplier_invoice).where(eq(s.supplier_invoice.organization_id, orgId))
    await admin.delete(s.purchase_order).where(eq(s.purchase_order.organization_id, orgId))
    await admin.delete(s.role_permission).where(eq(s.role_permission.organization_id, orgId))
    await admin.delete(s.sale).where(eq(s.sale.organization_id, orgId))
    await admin.delete(s.product).where(eq(s.product.organization_id, orgId))
    await admin.delete(s.customer).where(eq(s.customer.organization_id, orgId))
    await admin.delete(s.branch).where(eq(s.branch.organization_id, orgId))
    await admin.delete(s.organization).where(eq(s.organization.id, orgId))
    await admin.delete(s.user).where(eq(s.user.id, `rls-user-${orgId}`))
  }
}

async function seed(orgId: string, tag: string) {
  await admin.insert(s.organization).values({ id: orgId, name: tag, createdAt: new Date() })
  const [b] = await admin.insert(s.branch).values({ organization_id: orgId, name: `${tag}-branch` }).returning()
  const [p] = await admin.insert(s.product).values({ organization_id: orgId, name: `${tag}-product`, base_unit: "tablet", selling_price: "5.00" }).returning()
  await admin.insert(s.role_permission).values({ organization_id: orgId, role: "cashier", capability: "reports.view", allowed: true })
  // ADR-024: receiving a batch writes its first stock_movement row (trigger).
  await admin.insert(s.product_batch).values({ organization_id: orgId, product_id: p.id, branch_id: b.id, batch_number: `${tag}-B1`, expiry_date: "2027-06-30", quantity_received: 10, quantity_remaining: 10 })
  const [po] = await admin.insert(s.purchase_order).values({ organization_id: orgId, branch_id: b.id, po_number: `PO-${tag}` }).returning()
  await admin.insert(s.purchase_order_item).values({ purchase_order_id: po.id, product_id: p.id, product_name: p.name, quantity_ordered: 3 })
  // ADR-025 supplier invoice + one line.
  const [si] = await admin.insert(s.supplier_invoice).values({ organization_id: orgId, branch_id: b.id, purchase_order_id: po.id, invoice_number: `INV-${tag}`, invoice_date: "2026-12-01", line_count: 1 }).returning()
  await admin.insert(s.supplier_invoice_item).values({ organization_id: orgId, invoice_id: si.id, product_id: p.id, product_name: p.name, batch_number: `${tag}-B1`, expiry_date: "2027-06-30", packs: 1, quantity: 10 })
  const [dev] = await admin.insert(s.device).values({ organization_id: orgId, branch_id: b.id, name: `${tag}-tablet`, device_code: "D01", token_hash: `hash-${tag}` }).returning()
  await admin.insert(s.device_stock_allocation).values({ device_id: dev.id, product_id: p.id, quantity: 5, reserved_until: new Date(Date.now() + 3_600_000) })
  await admin.insert(s.sync_issue).values({ organization_id: orgId, branch_id: b.id, device_id: dev.id, kind: "late_sync", details: { tag } })
  await admin.insert(s.sync_tombstone).values({ organization_id: orgId, entity: "product", entity_id: `gone-${tag}` })
  const [cust] = await admin.insert(s.customer).values({ organization_id: orgId, full_name: `${tag}-customer`, phone: "+254712000999" }).returning()
  const [credSale] = await admin.insert(s.sale).values({ organization_id: orgId, branch_id: b.id, payment_method: "credit", total_amount: "5.00", customer_id: cust.id }).returning()
  await admin.insert(s.credit_entry).values({ organization_id: orgId, branch_id: b.id, customer_id: cust.id, kind: "sale", amount: "5.00", sale_id: credSale.id })
  await admin.insert(s.sale).values({ organization_id: orgId, branch_id: b.id, payment_method: "cash", total_amount: "5.00" })
  // Org B's request is already decided, so a pending insert for B can only be
  // stopped by RLS (not by the one-pending-per-org unique index).
  await admin.insert(s.trial_extension_request).values({ organization_id: orgId, message: `${tag}-please`, status: tag === "B" ? "declined" : "pending" })
  await admin.insert(s.trial_grant).values({ organization_id: orgId, email_canonical: `owner-${tag.toLowerCase()}@rls.test`, source: "signup", trial_days: 14, granted: true })
  await admin.insert(s.closed_tenant).values({ organization_id: orgId, name: `${tag} closed record`, kind: "close", reason: "rls test" })
  await admin.insert(s.user).values({ id: `rls-user-${orgId}`, name: `${tag} owner`, email: `rls-user-${tag.toLowerCase()}@rls.test`, emailVerified: true, createdAt: new Date(), updatedAt: new Date() })
  await admin.insert(s.reminder_digest).values({ organization_id: orgId, user_id: `rls-user-${orgId}`, digest_date: "2026-10-16", appointment_count: 1, email_status: "sent" })
  await admin.insert(s.user_activity_day).values({ organization_id: orgId, user_id: `rls-user-${orgId}`, day: "2026-10-23", logins: 1, pings: 3, sources: ["web"] })
  await admin.insert(s.platform_tenant_note).values({ organization_id: orgId, kind: "call", body: `${tag} owner said stock is late` })
  await admin.insert(s.notification_state).values({ organization_id: orgId, user_id: `rls-user-${orgId}`, key: "low:x", seen_fp: "low" })
  await admin.insert(s.mpesa_stk_request).values({ organization_id: orgId, checkout_request_id: `ws_CO_rls_${orgId}`, phone: "254700000000", amount: "1" })
  // ADR-018 approval requests (needs the user row above).
  await admin.insert(s.device_request).values({
    organization_id: orgId, user_id: `rls-user-${orgId}`, suggested_name: `${tag} counter`, code: "123456",
    secret_hash: `req-${tag}`, expires_at: new Date(Date.now() + 900_000),
  })
  // ADR-020 stock take session + one counted line.
  const [sc] = await admin.insert(s.stock_count).values({ organization_id: orgId, branch_id: b.id, kind: "count", title: `${tag} shelf` }).returning()
  await admin.insert(s.stock_count_line).values({ id: crypto.randomUUID(), organization_id: orgId, count_id: sc.id, product_id: p.id, expiry_date: "2027-06-30", counted_qty: 3 })
  await admin.insert(s.idempotency_key).values({ organization_id: orgId, key: `k-rls-test-${tag}`, scope: "batch.create", status_code: 201, response: { tag } })
  // ADR-021 cashier station: the add-on (operator-granted) and one open order.
  await admin.insert(s.org_addon).values({ organization_id: orgId, addon_code: "cashier_station" })
  const [co] = await admin.insert(s.counter_order).values({
    organization_id: orgId, branch_id: b.id, business_date: "2026-11-17", number: 1, sent_by: `rls-user-${orgId}`,
    subtotal: "5.00", total_amount: "5.00", expires_at: new Date(Date.now() + 1_800_000),
  }).returning()
  await admin.insert(s.counter_order_item).values({
    order_id: co.id, organization_id: orgId, product_id: p.id, product_name: p.name, base_unit: "tablet",
    quantity: 1, unit_price: "5.00", line_total: "5.00",
  })
}

async function run() {
  await cleanup()
  await seed(T1, "A")
  await seed(T2, "B")

  const tables: Array<[string, any]> = [
    ["branch", s.branch], ["product", s.product], ["customer", s.customer], ["sale", s.sale],
    ["role_permission", s.role_permission], ["purchase_order", s.purchase_order],
    ["device", s.device], ["sync_issue", s.sync_issue], ["sync_tombstone", s.sync_tombstone],
    ["trial_extension_request", s.trial_extension_request], ["idempotency_key", s.idempotency_key],
    ["device_request", s.device_request],
    ["stock_count", s.stock_count], ["stock_count_line", s.stock_count_line],
    ["notification_state", s.notification_state],
    ["mpesa_stk_request", s.mpesa_stk_request],
    ["org_addon", s.org_addon], ["counter_order", s.counter_order], ["counter_order_item", s.counter_order_item],
    ["product_batch", s.product_batch], ["stock_movement", s.stock_movement],
    ["supplier_invoice", s.supplier_invoice], ["supplier_invoice_item", s.supplier_invoice_item],
    ["credit_entry", s.credit_entry],
  ]

  // Each org sees only its own rows on each table.
  for (const [name, table] of tables) {
    const rows = await withTenant(T1, (db: any) => db.select().from(table))
    const all = await admin.select().from(table)
    const fromOtherOrg = rows.filter((r: any) => r.organization_id === T2).length
    const ownVisible = rows.filter((r: any) => r.organization_id === T1).length
    if (fromOtherOrg === 0 && ownVisible >= 1 && rows.length < all.length)
      ok(`${name}: org A sees its own (${ownVisible}), none of org B`)
    else
      bad(`${name}: leaked=${fromOtherOrg} own=${ownVisible} visible=${rows.length} total=${all.length}`)
  }

  // stock_movement is append-only and written only by its trigger: the app
  // role can't insert, rewrite or delete history, even its own (ADR-024).
  {
    const [mine] = await admin.select().from(s.stock_movement).where(eq(s.stock_movement.organization_id, T1)).limit(1)
    const attempts: Array<[string, (db: any) => Promise<unknown>]> = [
      ["insert", (db) => db.insert(s.stock_movement).values({ ...mine, id: crypto.randomUUID(), seq: undefined })],
      ["update", (db) => db.update(s.stock_movement).set({ note: "rewritten" }).where(eq(s.stock_movement.id, mine.id))],
      ["delete", (db) => db.delete(s.stock_movement).where(eq(s.stock_movement.id, mine.id))],
    ]
    for (const [verb, run] of attempts) {
      try {
        await withTenant(T1, run)
        bad(`stock_movement: app role could ${verb} history`)
      } catch {
        ok(`stock_movement: app role can't ${verb} history`)
      }
    }
  }

  // supplier_invoice_item rows are what went into stock: the app can't rewrite or remove them (ADR-025).
  {
    const [line] = await admin.select().from(s.supplier_invoice_item).where(eq(s.supplier_invoice_item.organization_id, T1)).limit(1)
    for (const [verb, run] of [
      ["update", (db: any) => db.update(s.supplier_invoice_item).set({ packs: 99 }).where(eq(s.supplier_invoice_item.id, line.id))],
      ["delete", (db: any) => db.delete(s.supplier_invoice_item).where(eq(s.supplier_invoice_item.id, line.id))],
    ] as Array<[string, (db: any) => Promise<unknown>]>) {
      try {
        await withTenant(T1, run)
        bad(`supplier_invoice_item: app role could ${verb} a received line`)
      } catch {
        ok(`supplier_invoice_item: app role can't ${verb} a received line`)
      }
    }
  }

  // credit_entry is the debt ledger (ADR-026): append-only for the app, and
  // a pharmacy can't add a debt to another pharmacy's customer.
  {
    const [mine] = await admin.select().from(s.credit_entry).where(eq(s.credit_entry.organization_id, T1)).limit(1)
    const [theirs] = await admin.select().from(s.credit_entry).where(eq(s.credit_entry.organization_id, T2)).limit(1)
    for (const [verb, run] of [
      ["update", (db: any) => db.update(s.credit_entry).set({ amount: "1.00" }).where(eq(s.credit_entry.id, mine.id))],
      ["delete", (db: any) => db.delete(s.credit_entry).where(eq(s.credit_entry.id, mine.id))],
      ["insert for org B", (db: any) => db.insert(s.credit_entry).values({ organization_id: T2, customer_id: theirs.customer_id, kind: "write_off", amount: "5.00" })],
    ] as Array<[string, (db: any) => Promise<unknown>]>) {
      try {
        await withTenant(T1, run)
        bad(`credit_entry: app role could ${verb}`)
      } catch {
        ok(`credit_entry: app role can't ${verb}`)
      }
    }
  }

  // purchase_order_item has no organization_id — it's scoped through its PO.
  {
    const ownPoIds = new Set((await admin.select().from(s.purchase_order).where(eq(s.purchase_order.organization_id, T1))).map((r: any) => r.id))
    const items = await withTenant(T1, (db: any) => db.select().from(s.purchase_order_item))
    const leaked = items.filter((i: any) => !ownPoIds.has(i.purchase_order_id)).length
    leaked === 0 && items.length >= 1
      ? ok(`purchase_order_item: org A sees its own (${items.length}), none of org B`)
      : bad(`purchase_order_item: leaked=${leaked} visible=${items.length}`)
  }

  // device_stock_allocation is scoped through its device.
  {
    const ownDevIds = new Set((await admin.select().from(s.device).where(eq(s.device.organization_id, T1))).map((r: any) => r.id))
    const allocs = await withTenant(T1, (db: any) => db.select().from(s.device_stock_allocation))
    const leaked = allocs.filter((a: any) => !ownDevIds.has(a.device_id)).length
    leaked === 0 && allocs.length >= 1
      ? ok(`device_stock_allocation: org A sees its own (${allocs.length}), none of org B`)
      : bad(`device_stock_allocation: leaked=${leaked} visible=${allocs.length}`)
  }

  // Branch lock: a branch-locked session pinned to another branch sees no POs.
  {
    const visible = await withTenant({ organizationId: T1, role: "pharmacist", branchId: "00000000-0000-0000-0000-000000000001", branchLocked: true },
      (db: any) => db.select().from(s.purchase_order))
    visible.length === 0 ? ok("purchase_order: branch-locked session sees no other branch's POs") : bad(`purchase_order branch lock leaked ${visible.length}`)
  }

  // reminder_digest is operator-only too (only the reminder cron, as dbAdmin).
  {
    const visible = await withTenant({ organizationId: T1, role: "owner" }, (db: any) => db.select().from(s.reminder_digest))
    const total = (await admin.select().from(s.reminder_digest)).length
    visible.length === 0 && total >= 2
      ? ok(`reminder_digest: tenant session sees 0 of ${total} rows (operator-only)`)
      : bad(`reminder_digest: tenant session sees ${visible.length} rows (total ${total})`)
  }

  // trial_grant is operator-only: no tenant session may read ANY row (incl. its own).
  {
    const visible = await withTenant({ organizationId: T1, role: "owner" }, (db: any) => db.select().from(s.trial_grant))
    const total = (await admin.select().from(s.trial_grant)).length
    visible.length === 0 && total >= 2
      ? ok(`trial_grant: tenant session sees 0 of ${total} rows (operator-only)`)
      : bad(`trial_grant: tenant session sees ${visible.length} rows (total ${total})`)
    try {
      await withTenant({ organizationId: T1, role: "owner" }, (db: any) => db.insert(s.trial_grant).values({ organization_id: T1, email_canonical: "sneaky@rls.test", source: "signup" }))
      bad("trial_grant: tenant insert succeeded (should be blocked)")
    } catch {
      ok("trial_grant: tenant insert blocked")
    }
  }

  // closed_tenant (migration 048) is operator-only: no tenant session may read or write ANY row.
  {
    const visible = await withTenant({ organizationId: T1, role: "owner" }, (db: any) => db.select().from(s.closed_tenant))
    const total = (await admin.select().from(s.closed_tenant)).length
    visible.length === 0 && total >= 2
      ? ok(`closed_tenant: tenant session sees 0 of ${total} rows (operator-only)`)
      : bad(`closed_tenant: tenant session sees ${visible.length} rows (total ${total})`)
    try {
      await withTenant({ organizationId: T1, role: "owner" }, (db: any) => db.insert(s.closed_tenant).values({ organization_id: "sneaky", name: "x", kind: "close" }))
      bad("closed_tenant: tenant insert succeeded (should be blocked)")
    } catch {
      ok("closed_tenant: tenant insert blocked")
    }
  }

  // Operator insights (migration 040): usage history and the operator's notes
  // are invisible to every tenant session, and tenants can't write them.
  for (const [name, table, row] of [
    ["user_activity_day", s.user_activity_day, { organization_id: T1, user_id: `rls-user-${T1}`, day: "2026-10-24", logins: 1 }],
    ["platform_tenant_note", s.platform_tenant_note, { organization_id: T1, kind: "note", body: "sneaky" }],
  ] as const) {
    const visible = await withTenant({ organizationId: T1, role: "owner" }, (db: any) => db.select().from(table))
    const total = (await admin.select().from(table as any)).length
    visible.length === 0 && total >= 2
      ? ok(`${name}: tenant session sees 0 of ${total} rows (operator-only)`)
      : bad(`${name}: tenant session sees ${visible.length} rows (total ${total})`)
    try {
      await withTenant({ organizationId: T1, role: "owner" }, (db: any) => db.insert(table).values(row))
      bad(`${name}: tenant insert succeeded (should be blocked)`)
    } catch {
      ok(`${name}: tenant insert blocked`)
    }
  }

  // trial_extension_request: tenants can't decide their own request or file one for another org.
  {
    const updated = await withTenant({ organizationId: T1, role: "owner" }, (db: any) =>
      db.update(s.trial_extension_request).set({ status: "approved" }).where(eq(s.trial_extension_request.organization_id, T1)).returning())
    updated.length === 0 ? ok("trial_extension_request: tenant cannot approve its own request") : bad(`trial_extension_request: tenant updated ${updated.length} row(s)`)
    try {
      await withTenant({ organizationId: T1, role: "owner" }, (db: any) => db.insert(s.trial_extension_request).values({ organization_id: T2, message: "sneaky" }))
      bad("trial_extension_request: cross-tenant insert succeeded (should be blocked)")
    } catch {
      ok("trial_extension_request: cross-tenant insert blocked")
    }
  }

  // org_addon: a tenant reads its own add-ons but can never grant, change or
  // cancel one (only the billing webhook / operator, as app_owner).
  {
    try {
      await withTenant({ organizationId: T1, role: "owner" }, (db: any) => db.insert(s.org_addon).values({ organization_id: T1, addon_code: "sneaky" }))
      bad("org_addon: tenant insert succeeded (should be blocked)")
    } catch {
      ok("org_addon: tenant insert blocked")
    }
    const updated = await withTenant({ organizationId: T1, role: "owner" }, (db: any) =>
      db.update(s.org_addon).set({ status: "cancelled" }).where(eq(s.org_addon.organization_id, T1)).returning())
    updated.length === 0 ? ok("org_addon: tenant cannot change its own add-on") : bad(`org_addon: tenant updated ${updated.length} row(s)`)
    const catalogue = await withTenant(T1, (db: any) => db.select().from(s.addon))
    catalogue.some((a: any) => a.code === "cashier_station") ? ok("addon: catalogue readable by tenants") : bad("addon: catalogue not readable")
  }

  // counter_order: no inserting an order into another tenant.
  try {
    const [b2] = await admin.select().from(s.branch).where(eq(s.branch.organization_id, T2))
    await withTenant(T1, (db: any) => db.insert(s.counter_order).values({
      organization_id: T2, branch_id: b2.id, business_date: "2026-11-17", number: 99, sent_by: `rls-user-${T1}`,
      subtotal: "1.00", total_amount: "1.00", expires_at: new Date(),
    }))
    bad("counter_order: cross-tenant insert succeeded (should be blocked)")
  } catch {
    ok("counter_order: cross-tenant insert blocked")
  }

  // Deny-by-default: no org set → nothing visible.
  const noneVisible = await withTenant("", (db: any) => db.select().from(s.product))
  noneVisible.length === 0 ? ok("deny-by-default: no org → 0 products") : bad(`deny-by-default leaked ${noneVisible.length}`)

  // Cross-tenant write blocked by RLS WITH CHECK.
  try {
    await withTenant(T1, (db: any) => db.insert(s.product).values({ organization_id: T2, name: "sneaky", base_unit: "tablet", selling_price: "1.00" }))
    bad("cross-tenant insert succeeded (should be blocked)")
  } catch {
    ok("cross-tenant insert blocked by RLS")
  }

  await cleanup()
  console.log(failures === 0 ? "\n\x1b[32mRLS ISOLATION: ALL PASS\x1b[0m" : `\n\x1b[31mRLS ISOLATION: ${failures} FAILURE(S)\x1b[0m`)
  process.exit(failures === 0 ? 0 : 1)
}

run().catch((e) => { console.error(e); process.exit(1) })
