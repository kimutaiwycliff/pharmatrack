import { sql } from "drizzle-orm"
import type { DrizzleDB } from "@pharmatrack/db"
import type { MovementRow, MovementSummary, StockKind } from "./kinds"

export { KIND_LABEL, type MovementRow, type MovementSummary } from "./kinds"


export interface MovementQuery {
  productId: string
  /** null = every branch the caller may see. */
  branchId: string | null
  batchId?: string | null
  kinds?: StockKind[]
  /** Nairobi calendar days, inclusive (YYYY-MM-DD). */
  from?: string | null
  to?: string | null
  limit: number
  offset: number
}

/**
 * The stock card (ADR-024): a product's movements, newest first, each with the
 * running stock balance it left behind. The balance runs over every movement
 * in scope (branch / all branches) since the first one, so date and kind
 * filters only hide rows; they never change the balance shown.
 */
export async function loadMovements(db: DrizzleDB, q: MovementQuery): Promise<{ rows: MovementRow[]; total: number }> {
  const branch = q.branchId ? sql`and m.branch_id = ${q.branchId}` : sql``
  const filters = [
    q.batchId ? sql`and r.batch_id = ${q.batchId}` : sql``,
    q.kinds?.length ? sql`and r.kind in (${sql.join(q.kinds.map((k) => sql`${k}`), sql`, `)})` : sql``,
    q.from ? sql`and r.created_at >= (${q.from}::date)::timestamp at time zone 'Africa/Nairobi'` : sql``,
    q.to ? sql`and r.created_at < ((${q.to}::date + 1)::timestamp at time zone 'Africa/Nairobi')` : sql``,
  ]

  const rows = (await db.execute(sql`
    with running as (
      select m.*, sum(m.quantity_delta) over (order by m.created_at, m.seq rows between unbounded preceding and current row)::int as balance_after
      from stock_movement m
      where m.product_id = ${q.productId} ${branch}
    )
    select r.id, r.created_at, r.kind, r.branch_id, b.name as branch_name, r.batch_id, r.batch_number,
           to_char(r.expiry_date, 'YYYY-MM-DD') as expiry_date,
           r.quantity_before, r.quantity_delta, r.quantity_after, r.balance_after,
           r.source_type, r.source_id, r.source_ref, r.note, u.name as actor_name, r.backfilled,
           count(*) over ()::int as total
    from running r
    left join branch b on b.id = r.branch_id
    left join "user" u on u.id = r.actor_id
    where true ${sql.join(filters, sql` `)}
    order by r.created_at desc, r.seq desc
    limit ${q.limit} offset ${q.offset}
  `)) as unknown as Array<Omit<MovementRow, "created_at"> & { total: number; created_at: string | Date }>

  const total = rows[0]?.total ?? 0
  return {
    total,
    rows: rows.map(({ created_at, ...rest }) => {
      const r: Partial<typeof rest> = { ...rest }
      delete r.total // the window count rides on every row; the response carries it once
      return { ...(r as Omit<typeof rest, "total">), created_at: new Date(created_at).toISOString() }
    }),
  }
}



/** Opening → in → out → closing for the stock card's period (Nairobi days). */
export async function loadMovementSummary(
  db: DrizzleDB,
  q: Pick<MovementQuery, "productId" | "branchId" | "from" | "to">,
): Promise<MovementSummary> {
  const branch = q.branchId ? sql`and branch_id = ${q.branchId}` : sql``
  const start = q.from ? sql`(${q.from}::date)::timestamp at time zone 'Africa/Nairobi'` : sql`'-infinity'::timestamptz`
  const end = q.to ? sql`((${q.to}::date + 1)::timestamp at time zone 'Africa/Nairobi')` : sql`'infinity'::timestamptz`
  const [r] = (await db.execute(sql`
    select
      coalesce(sum(quantity_delta) filter (where created_at < ${start}), 0)::int as opening,
      coalesce(sum(quantity_delta) filter (where created_at >= ${start} and created_at < ${end} and quantity_delta > 0), 0)::int as added,
      coalesce(-sum(quantity_delta) filter (where created_at >= ${start} and created_at < ${end} and quantity_delta < 0), 0)::int as removed,
      coalesce(-sum(quantity_delta) filter (where created_at >= ${start} and created_at < ${end} and kind = 'sale'), 0)::int as sold,
      coalesce(sum(quantity_delta), 0)::int as current
    from stock_movement
    where product_id = ${q.productId} ${branch}
  `)) as unknown as Array<Omit<MovementSummary, "closing">>
  const s = r ?? { opening: 0, added: 0, removed: 0, sold: 0, current: 0 }
  return { ...s, closing: s.opening + s.added - s.removed }
}
