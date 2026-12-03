import { pgTable, uuid, text, integer, numeric, timestamp, date, jsonb, primaryKey, bigint, boolean } from "drizzle-orm/pg-core"
import { organization, user } from "./auth"
import { branch } from "./tenancy"
import { product, supplier } from "./catalogue"
import { purchase_order_item, supplier_invoice } from "./purchasing"

// Mirrors the inventory section of infra/migrations/004_domain.sql.

export const product_batch = pgTable("product_batch", {
  id: uuid("id").primaryKey().defaultRandom(),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  product_id: uuid("product_id").notNull().references(() => product.id, { onDelete: "cascade" }),
  branch_id: uuid("branch_id").notNull().references(() => branch.id),
  supplier_id: uuid("supplier_id").references(() => supplier.id),
  batch_number: text("batch_number").notNull(),
  expiry_date: date("expiry_date").notNull(),
  quantity_received: integer("quantity_received").notNull(),
  quantity_remaining: integer("quantity_remaining").notNull(),
  cost_price: numeric("cost_price", { precision: 12, scale: 2 }),
  received_by: text("received_by").references(() => user.id),
  received_at: timestamp("received_at", { withTimezone: true }).notNull().defaultNow(),
  // Which PO line this batch was received against (migration 027).
  purchase_order_item_id: uuid("purchase_order_item_id").references(() => purchase_order_item.id, { onDelete: "set null" }),
  // The supplier invoice this batch arrived on (migration 051).
  supplier_invoice_id: uuid("supplier_invoice_id").references(() => supplier_invoice.id, { onDelete: "set null" }),
})

export const stock_adjustment = pgTable("stock_adjustment", {
  id: uuid("id").primaryKey().defaultRandom(),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  batch_id: uuid("batch_id").notNull().references(() => product_batch.id),
  reason: text("reason").notNull(),
  delta: integer("delta").notNull(),
  quantity_before: integer("quantity_before").notNull(),
  quantity_after: integer("quantity_after").notNull(),
  note: text("note"),
  adjusted_by: text("adjusted_by").references(() => user.id),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})

/** Stock movement ledger (migration 050, ADR-024): one row per batch quantity
 *  change, written only by the trg_batch_stock_movement trigger. Read-only to
 *  the app. No FKs on product/batch/branch: history outlives deletes. */
export const stock_movement = pgTable("stock_movement", {
  id: uuid("id").primaryKey().defaultRandom(),
  seq: bigint("seq", { mode: "number" }).notNull(),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  branch_id: uuid("branch_id").notNull(),
  product_id: uuid("product_id").notNull(),
  batch_id: uuid("batch_id").notNull(),
  batch_number: text("batch_number"),
  expiry_date: date("expiry_date"),
  kind: text("kind").notNull(),
  quantity_before: integer("quantity_before").notNull(),
  quantity_delta: integer("quantity_delta").notNull(),
  quantity_after: integer("quantity_after").notNull(),
  source_type: text("source_type"),
  source_id: text("source_id"),
  source_ref: text("source_ref"),
  note: text("note"),
  actor_id: text("actor_id"),
  backfilled: boolean("backfilled").notNull().default(false),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})

export const controlled_substance_log = pgTable("controlled_substance_log", {
  id: uuid("id").primaryKey().defaultRandom(),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  sale_item_id: uuid("sale_item_id"),
  pharmacist_name: text("pharmacist_name"),
  pharmacist_reg: text("pharmacist_reg"),
  prescriber_name: text("prescriber_name"),
  prescriber_reg: text("prescriber_reg"),
  patient_id: text("patient_id"),
  quantity: integer("quantity").notNull(),
  batch_number: text("batch_number"),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})

// Mirrors infra/migrations/031_idempotency_key.sql. One row per client
// submission of a stock-creating write; see apps/web/lib/api/idempotency.ts.
export const idempotency_key = pgTable("idempotency_key", {
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  key: text("key").notNull(),
  scope: text("scope").notNull(),
  status_code: integer("status_code"),
  response: jsonb("response"),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
}, (t) => [primaryKey({ columns: [t.organization_id, t.key] })])
