import { sql } from "drizzle-orm"
import type { DrizzleDB } from "@pharmatrack/db"
import { toCents } from "@pharmatrack/core"

// Reading the credit ledger (ADR-026): who owes what, and each customer's
// statement. Balances are summed in cents (ADR-008). The ledger is per
// organization: a customer's debt follows them to any branch.

export interface DebtorRow {
  customer_id: string
  full_name: string
  phone: string | null
  /** KES owed now (sales − repayments − write-offs − reversals). */
  balance: number
  total_credit: number
  total_repaid: number
  credit_sales: number
  last_credit_at: string | null
  last_payment_at: string | null
}

export interface StatementEntry {
  id: string
  kind: "sale" | "repayment" | "write_off" | "reversal"
  amount: number
  /** + for a sale, − for everything else (KES). */
  signed: number
  /** Balance after this entry (KES). */
  balance: number
  method: string | null
  reference: string | null
  note: string | null
  sale_id: string | null
  receipt_number: string | null
  branch_name: string | null
  recorded_by_name: string | null
  created_at: string
}

const kes = (cents: number) => cents / 100
const rowsOf = <T,>(r: unknown) => r as T[]

/** The signed amount of an entry in cents: a sale adds to the debt, the rest take away. */
export const signedCents = (kind: string, amount: string | number) => (kind === "sale" ? 1 : -1) * toCents(amount)

/** What one customer owes now, in KES. */
export async function customerBalance(db: DrizzleDB, customerId: string): Promise<number> {
  const [r] = rowsOf<{ cents: string | null }>(await db.execute(sql`
    select sum(case when kind = 'sale' then round(amount * 100) else -round(amount * 100) end) as cents
    from credit_entry where customer_id = ${customerId}`))
  return kes(Number(r?.cents ?? 0))
}

/** Customers with credit history. `owing` keeps only those who owe something now. */
export async function listDebtors(db: DrizzleDB, opts: { q?: string; owing?: boolean; limit?: number; offset?: number } = {}) {
  const q = opts.q?.trim()
  const digits = q?.replace(/\D/g, "") ?? ""
  const search = q
    ? sql`and (c.full_name ilike ${"%" + q + "%"}${digits.length >= 3 ? sql` or regexp_replace(coalesce(c.phone, ''), '\\D', '', 'g') like ${"%" + digits.replace(/^0/, "") + "%"}` : sql``})`
    : sql``
  const having = opts.owing === false ? sql`` : sql`having sum(case when e.kind = 'sale' then round(e.amount * 100) else -round(e.amount * 100) end) > 0`
  const base = sql`
    from credit_entry e join customer c on c.id = e.customer_id
    where true ${search}
    group by c.id, c.full_name, c.phone
    ${having}`
  const rows = rowsOf<{
    customer_id: string; full_name: string; phone: string | null; balance_cents: string; credit_cents: string; repaid_cents: string
    credit_sales: number; last_credit_at: string | null; last_payment_at: string | null
  }>(await db.execute(sql`
    select c.id as customer_id, c.full_name, c.phone,
           sum(case when e.kind = 'sale' then round(e.amount * 100) else -round(e.amount * 100) end) as balance_cents,
           coalesce(sum(round(e.amount * 100)) filter (where e.kind = 'sale'), 0) as credit_cents,
           coalesce(sum(round(e.amount * 100)) filter (where e.kind = 'repayment'), 0) as repaid_cents,
           count(*) filter (where e.kind = 'sale')::int as credit_sales,
           max(e.created_at) filter (where e.kind = 'sale') as last_credit_at,
           max(e.created_at) filter (where e.kind = 'repayment') as last_payment_at
    ${base}
    order by balance_cents desc, c.full_name
    limit ${opts.limit ?? 50} offset ${opts.offset ?? 0}`))
  const [totals] = rowsOf<{ debtors: number; outstanding_cents: string | null }>(await db.execute(sql`
    select count(*)::int as debtors, sum(balance_cents) as outstanding_cents from (
      select sum(case when e.kind = 'sale' then round(e.amount * 100) else -round(e.amount * 100) end) as balance_cents
      ${base}) t`))
  const debtors: DebtorRow[] = rows.map((r) => ({
    customer_id: r.customer_id, full_name: r.full_name, phone: r.phone,
    balance: kes(Number(r.balance_cents)), total_credit: kes(Number(r.credit_cents)), total_repaid: kes(Number(r.repaid_cents)),
    credit_sales: r.credit_sales,
    last_credit_at: r.last_credit_at ? new Date(r.last_credit_at).toISOString() : null,
    last_payment_at: r.last_payment_at ? new Date(r.last_payment_at).toISOString() : null,
  }))
  return { debtors, total: totals?.debtors ?? 0, outstanding: kes(Number(totals?.outstanding_cents ?? 0)) }
}

/** One customer's statement: every entry, oldest first, with the running balance. */
export async function loadStatement(db: DrizzleDB, customerId: string) {
  const [c] = rowsOf<{ id: string; full_name: string; phone: string | null; created_at: string }>(await db.execute(sql`
    select id, full_name, phone, created_at from customer where id = ${customerId}`))
  if (!c) return null
  const rows = rowsOf<{
    id: string; kind: StatementEntry["kind"]; amount: string; method: string | null; reference: string | null; note: string | null
    sale_id: string | null; receipt_number: string | null; branch_name: string | null; recorded_by_name: string | null; created_at: string
  }>(await db.execute(sql`
    select e.id, e.kind, e.amount, e.method, e.reference, e.note, e.sale_id, s.receipt_number,
           b.name as branch_name, u.name as recorded_by_name, e.created_at
    from credit_entry e
    left join sale s on s.id = e.sale_id
    left join branch b on b.id = e.branch_id
    left join "user" u on u.id = e.recorded_by
    where e.customer_id = ${customerId}
    order by e.seq`))
  let running = 0
  const entries: StatementEntry[] = rows.map((r) => {
    const signed = signedCents(r.kind, r.amount)
    running += signed
    return {
      id: r.id, kind: r.kind, amount: Number(r.amount), signed: kes(signed), balance: kes(running),
      method: r.method, reference: r.reference, note: r.note, sale_id: r.sale_id, receipt_number: r.receipt_number,
      branch_name: r.branch_name, recorded_by_name: r.recorded_by_name, created_at: new Date(r.created_at).toISOString(),
    }
  })
  return {
    customer: { id: c.id, full_name: c.full_name, phone: c.phone },
    balance: kes(running),
    entries,
  }
}

/** The customer with this phone (matched on its last nine digits) and what they owe. */
export async function lookupByPhone(db: DrizzleDB, phone: string) {
  const nsn = phone.replace(/\D/g, "").slice(-9)
  if (nsn.length !== 9) return { customer: null, balance: 0 }
  const [c] = rowsOf<{ id: string; full_name: string }>(await db.execute(sql`
    select id, full_name from customer
    where right(regexp_replace(coalesce(phone, ''), '\\D', '', 'g'), 9) = ${nsn}
    order by created_at limit 1`))
  if (!c) return { customer: null, balance: 0 }
  return { customer: c, balance: await customerBalance(db, c.id) }
}
