import { pgTable, uuid, text, integer, numeric, timestamp, date } from "drizzle-orm/pg-core"
import { organization, user } from "./auth"
import { branch } from "./tenancy"
import { product, supplier } from "./catalogue"

// Mirrors infra/migrations/027_purchase_orders.sql. PO line quantities and
// costs are per PACK; receiving converts to base units for product_batch.

export const purchase_order = pgTable("purchase_order", {
  id: uuid("id").primaryKey().defaultRandom(),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  branch_id: uuid("branch_id").notNull().references(() => branch.id),
  supplier_id: uuid("supplier_id").references(() => supplier.id, { onDelete: "set null" }),
  po_number: text("po_number").notNull(),
  status: text("status").notNull().default("draft"),
  expected_date: date("expected_date"),
  notes: text("notes"),
  /** The supplier's invoice/proforma number, if known when ordering (migration 051). */
  invoice_number: text("invoice_number"),
  created_by: text("created_by").references(() => user.id, { onDelete: "set null" }),
  sent_at: timestamp("sent_at", { withTimezone: true }),
  received_at: timestamp("received_at", { withTimezone: true }),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  updated_at: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
})

export const purchase_order_item = pgTable("purchase_order_item", {
  id: uuid("id").primaryKey().defaultRandom(),
  purchase_order_id: uuid("purchase_order_id").notNull().references(() => purchase_order.id, { onDelete: "cascade" }),
  product_id: uuid("product_id").references(() => product.id, { onDelete: "set null" }),
  product_name: text("product_name").notNull(),
  product_strength: text("product_strength"),
  pack_label: text("pack_label"),
  units_per_pack: integer("units_per_pack").notNull().default(1),
  quantity_ordered: integer("quantity_ordered").notNull(),
  quantity_received: integer("quantity_received").notNull().default(0),
  unit_cost: numeric("unit_cost", { precision: 12, scale: 2 }),
  sort_order: integer("sort_order").notNull().default(0),
})

// Supplier invoices (migration 051, ADR-025): one per delivery, with or
// without a PO. Money is per PACK on lines; quantity is base units.
export const supplier_invoice = pgTable("supplier_invoice", {
  id: uuid("id").primaryKey().defaultRandom(),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  branch_id: uuid("branch_id").notNull().references(() => branch.id),
  supplier_id: uuid("supplier_id").references(() => supplier.id, { onDelete: "set null" }),
  supplier_name: text("supplier_name"),
  purchase_order_id: uuid("purchase_order_id").references(() => purchase_order.id, { onDelete: "set null" }),
  invoice_number: text("invoice_number"),
  invoice_date: date("invoice_date").notNull(),
  invoice_total: numeric("invoice_total", { precision: 12, scale: 2 }),
  lines_total: numeric("lines_total", { precision: 12, scale: 2 }),
  line_count: integer("line_count").notNull().default(0),
  uncosted_lines: integer("uncosted_lines").notNull().default(0),
  notes: text("notes"),
  received_by: text("received_by").references(() => user.id, { onDelete: "set null" }),
  received_at: timestamp("received_at", { withTimezone: true }).notNull().defaultNow(),
  updated_at: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
})

export const supplier_invoice_item = pgTable("supplier_invoice_item", {
  id: uuid("id").primaryKey().defaultRandom(),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  invoice_id: uuid("invoice_id").notNull().references(() => supplier_invoice.id, { onDelete: "cascade" }),
  product_id: uuid("product_id").references(() => product.id, { onDelete: "set null" }),
  product_name: text("product_name").notNull(),
  product_strength: text("product_strength"),
  // FK to product_batch exists in the DB; not declared here to avoid an
  // inventory ⇄ purchasing import cycle.
  batch_id: uuid("batch_id"),
  batch_number: text("batch_number").notNull(),
  expiry_date: date("expiry_date").notNull(),
  purchase_order_item_id: uuid("purchase_order_item_id").references(() => purchase_order_item.id, { onDelete: "set null" }),
  pack_label: text("pack_label"),
  units_per_pack: integer("units_per_pack").notNull().default(1),
  packs: integer("packs").notNull(),
  quantity: integer("quantity").notNull(),
  pack_cost: numeric("pack_cost", { precision: 12, scale: 2 }),
  line_total: numeric("line_total", { precision: 12, scale: 2 }),
  sort_order: integer("sort_order").notNull().default(0),
})
