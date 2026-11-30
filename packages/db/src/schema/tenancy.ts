import { pgTable, uuid, text, boolean, numeric, integer, timestamp, date, jsonb, primaryKey } from "drizzle-orm/pg-core"
import { organization, user } from "./auth"

// Mirrors infra/migrations/003_org_structure.sql. organization_id is TEXT
// (FK to Better Auth organization.id). dbmate SQL is the DDL source of truth
// (incl. RLS); this schema is the typed query surface.

export const branch = pgTable("branch", {
  id: uuid("id").primaryKey().defaultRandom(),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  name: text("name").notNull(),
  phone: text("phone"),
  address: text("address"),
  is_active: boolean("is_active").notNull().default(true),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  // Cashier station add-on (ADR-021, migration 046): off unless switched on.
  cashier_station_enabled: boolean("cashier_station_enabled").notNull().default(false),
  order_hold_minutes: integer("order_hold_minutes").notNull().default(30),
  order_desk_direct_sale: boolean("order_desk_direct_sale").notNull().default(false),
})

export const staff_profile = pgTable("staff_profile", {
  user_id: text("user_id").primaryKey().references(() => user.id, { onDelete: "cascade" }),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  role: text("role").notNull().default("cashier"),
  branch_id: uuid("branch_id").references(() => branch.id),
  phone: text("phone"),
  pin_hash: text("pin_hash"),
  is_active: boolean("is_active").notNull().default(true),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  updated_at: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
})

export const platform_admin = pgTable("platform_admin", {
  user_id: text("user_id").primaryKey().references(() => user.id, { onDelete: "cascade" }),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})

export const org_settings = pgTable("org_settings", {
  organization_id: text("organization_id").primaryKey().references(() => organization.id, { onDelete: "cascade" }),
  settings: jsonb("settings").notNull().default({}),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  updated_at: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
})

export const plan = pgTable("plan", {
  id: uuid("id").primaryKey().defaultRandom(),
  code: text("code").notNull().unique(),
  name: text("name").notNull(),
  price_kes: numeric("price_kes", { precision: 12, scale: 2 }).notNull().default("0"),
  interval: text("interval").notNull().default("monthly"),
  is_active: boolean("is_active").notNull().default(true),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})

export const subscription = pgTable("subscription", {
  id: uuid("id").primaryKey().defaultRandom(),
  organization_id: text("organization_id").notNull().unique().references(() => organization.id, { onDelete: "cascade" }),
  plan_id: uuid("plan_id").references(() => plan.id),
  status: text("status").notNull().default("trialing"),
  trial_ends_at: timestamp("trial_ends_at", { withTimezone: true }),
  current_period_end: timestamp("current_period_end", { withTimezone: true }),
  provider: text("provider"),
  provider_ref: text("provider_ref"),
  // Which trial_ends_at/current_period_end instance a reminder email was
  // already sent for — not just a boolean/timestamp of when it was sent.
  // See infra/migrations/023_subscription_reminders.sql.
  reminder_7d_sent_for: timestamp("reminder_7d_sent_for", { withTimezone: true }),
  reminder_1d_sent_for: timestamp("reminder_1d_sent_for", { withTimezone: true }),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  updated_at: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
})

export const subscription_payment = pgTable("subscription_payment", {
  id: uuid("id").primaryKey().defaultRandom(),
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  amount_kes: numeric("amount_kes", { precision: 12, scale: 2 }).notNull(),
  method: text("method"),
  reference: text("reference"),
  period_start: date("period_start"),
  period_end: date("period_end"),
  recorded_by: text("recorded_by").references(() => user.id),
  // 'pending' = owner self-reported a payment awaiting operator verification;
  // 'confirmed' = verified (operator-recorded rows default straight to this);
  // 'rejected' = operator could not verify the claim.
  status: text("status").notNull().default("confirmed"),
  claimed_by: text("claimed_by").references(() => user.id),
  // Migration 028.
  confirmed_at: timestamp("confirmed_at", { withTimezone: true }),
  // Migration 047: an add-on payment (null = the plan).
  addon_code: text("addon_code"),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})

// Soft-delete schedule (migration 017). One row per tenant pending deletion;
// a cron purges the org after scheduled_purge_at. Operator-only (RLS: no
// app_authenticated policy). Cancelling restores prev_subscription_status.
export const tenant_deletion = pgTable("tenant_deletion", {
  organization_id: text("organization_id").primaryKey().references(() => organization.id, { onDelete: "cascade" }),
  scheduled_purge_at: timestamp("scheduled_purge_at", { withTimezone: true }).notNull(),
  requested_at: timestamp("requested_at", { withTimezone: true }).notNull().defaultNow(),
  requested_by: text("requested_by").references(() => user.id),
  prev_subscription_status: text("prev_subscription_status"),
  reason: text("reason"),
  // Migration 048: "close" = never-started tenant closed from the console
  // (staff locked out at once, short grace); "delete" = the 30-day schedule.
  kind: text("kind").$type<"delete" | "close">().notNull().default("delete"),
  notified_at: timestamp("notified_at", { withTimezone: true }),
})

// Migration 048: permanent record of every closed / deleted tenant. No FK on
// organization_id so it outlives the purge. Operator-only (RLS, no policy).
export const closed_tenant = pgTable("closed_tenant", {
  organization_id: text("organization_id").primaryKey(),
  name: text("name").notNull(),
  owner_email: text("owner_email"),
  signed_up_at: timestamp("signed_up_at", { withTimezone: true }),
  kind: text("kind").$type<"delete" | "close">().notNull(),
  reason: text("reason"),
  closed_at: timestamp("closed_at", { withTimezone: true }).notNull().defaultNow(),
  closed_by: text("closed_by"),
  closed_by_email: text("closed_by_email"),
  scheduled_purge_at: timestamp("scheduled_purge_at", { withTimezone: true }),
  reopened_at: timestamp("reopened_at", { withTimezone: true }),
  purged_at: timestamp("purged_at", { withTimezone: true }),
  freed_accounts: integer("freed_accounts"),
})

// Per-tenant M-Pesa Daraja config (migration 016). Secrets are stored ENCRYPTED
// (see apps/web/lib/crypto.ts) — never plaintext. STK push uses these creds so
// money lands in the tenant's own till; unset/inactive → manual-confirm only.
export const mpesa_config = pgTable("mpesa_config", {
  organization_id: text("organization_id").primaryKey().references(() => organization.id, { onDelete: "cascade" }),
  environment: text("environment").notNull().default("sandbox"), // sandbox | production
  shortcode: text("shortcode"),
  shortcode_type: text("shortcode_type").notNull().default("buygoods"), // buygoods | paybill
  consumer_key: text("consumer_key"),
  consumer_secret_enc: text("consumer_secret_enc"),
  passkey_enc: text("passkey_enc"),
  active: boolean("active").notNull().default(false),
  verified_at: timestamp("verified_at", { withTimezone: true }),
  created_at: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  updated_at: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
})

// Per-org overrides of the role → capability defaults in
// packages/core/src/permissions.ts (migration 024). Owner is never stored.
export const role_permission = pgTable("role_permission", {
  organization_id: text("organization_id").notNull().references(() => organization.id, { onDelete: "cascade" }),
  role: text("role").notNull(),
  capability: text("capability").notNull(),
  allowed: boolean("allowed").notNull(),
  updated_by: text("updated_by").references(() => user.id, { onDelete: "set null" }),
  updated_at: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
}, (t) => [primaryKey({ columns: [t.organization_id, t.role, t.capability] })])
