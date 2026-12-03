import { and, eq, sql } from "drizzle-orm"
import { credit_entry, customer, type DrizzleDB } from "@pharmatrack/db"
import { keMobileError, normalizeKePhone } from "@pharmatrack/core"

// Sales on credit (ADR-026): the one place a credit sale's debt is written.
// Called inside the caller's tenant transaction by POST /api/sales and by the
// offline sync push, so both record a credit sale the same way.

/** The seller doesn't hold `pos.credit`. */
export class CreditNotAllowedError extends Error {
  constructor() { super("You don't have permission to sell on credit. Ask the owner or a manager.") }
}

/** The credit customer's name or phone is missing or not a real Kenyan mobile. */
export class InvalidCreditCustomerError extends Error {}

/** The validation a credit sale's customer must pass, or null when fine. */
export function creditCustomerProblem(name: string | null | undefined, phone: string | null | undefined): string | null {
  if (!name || name.trim().length < 2) return "Enter the customer's name for a credit sale"
  return keMobileError(phone)
}

/** The last nine digits: 0712…, 254712… and +254712… are the same number. */
const nsn = (phone: string) => phone.replace(/\D/g, "").slice(-9)

/**
 * The customer with this phone number, or a new one. Phones are matched on
 * their last nine digits, because older customers were saved as 07… as well
 * as +254…. A new customer is saved with the normalized +254 number.
 */
export async function findOrCreateCreditCustomer(
  db: DrizzleDB,
  orgId: string,
  name: string,
  phone: string,
  actorId: string | null,
): Promise<{ id: string; full_name: string; created: boolean }> {
  const problem = creditCustomerProblem(name, phone)
  if (problem) throw new InvalidCreditCustomerError(problem)
  const e164 = normalizeKePhone(phone)
  const [found] = await db.select({ id: customer.id, full_name: customer.full_name }).from(customer)
    .where(and(
      eq(customer.organization_id, orgId),
      sql`right(regexp_replace(coalesce(${customer.phone}, ''), '\\D', '', 'g'), 9) = ${nsn(e164)}`,
    ))
    .orderBy(customer.created_at)
    .limit(1)
  if (found) return { ...found, created: false }
  const [created] = await db.insert(customer).values({
    organization_id: orgId,
    full_name: name.trim().slice(0, 120),
    phone: e164,
    created_by: actorId,
  }).returning({ id: customer.id, full_name: customer.full_name })
  return { ...created!, created: true }
}

/**
 * Record a completed credit sale as a debt: the customer is found or created
 * by phone, the sale is linked to them, and a `sale` entry is added to the
 * credit ledger. Safe to call twice for one sale (unique per sale and kind).
 */
export async function recordCreditSale(db: DrizzleDB, args: {
  orgId: string
  branchId: string
  saleId: string
  shiftId: string | null
  amount: number
  customerName: string
  customerPhone: string
  actorId: string | null
}): Promise<{ customerId: string }> {
  const c = await findOrCreateCreditCustomer(db, args.orgId, args.customerName, args.customerPhone, args.actorId)
  await db.execute(sql`update sale set customer_id = ${c.id} where id = ${args.saleId}`)
  if (args.amount > 0) {
    await db.insert(credit_entry).values({
      organization_id: args.orgId,
      branch_id: args.branchId,
      customer_id: c.id,
      kind: "sale",
      amount: args.amount.toFixed(2),
      sale_id: args.saleId,
      shift_id: args.shiftId,
      recorded_by: args.actorId,
    }).onConflictDoNothing()
  }
  return { customerId: c.id }
}

/** Cash repayments taken during a shift: they are in that drawer at close. */
export async function shiftCashRepayments(db: DrizzleDB, shiftId: string): Promise<number> {
  const [row] = await db.select({ total: sql<string>`coalesce(sum(${credit_entry.amount}), 0)` }).from(credit_entry)
    .where(and(eq(credit_entry.shift_id, shiftId), eq(credit_entry.kind, "repayment"), eq(credit_entry.method, "cash")))
  return Number(row?.total ?? 0)
}
