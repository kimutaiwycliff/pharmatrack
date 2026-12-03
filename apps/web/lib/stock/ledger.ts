import { sql } from "drizzle-orm"
import type { DrizzleDB } from "@pharmatrack/db"

import type { StockKind } from "./kinds"

export { STOCK_KINDS, type StockKind } from "./kinds"

export interface StockTag {
  kind: StockKind
  /** The row that caused it: "sale", "purchase_order", "stock_adjustment", "stock_count", … */
  sourceType?: string | null
  sourceId?: string | null
  /** What a person would look up: receipt number, PO number, stock take title. */
  ref?: string | null
  actorId?: string | null
  note?: string | null
}

/**
 * Label the stock changes that follow, inside the caller's transaction
 * (ADR-024). The trg_batch_stock_movement trigger copies these onto every
 * stock_movement row it writes until the transaction ends or the tag is
 * replaced. Untagged changes are still recorded, as kind "other".
 */
export async function tagStockChange(db: DrizzleDB, tag: StockTag): Promise<void> {
  const v = (x: string | null | undefined) => (x ?? "").slice(0, 500)
  await db.execute(sql`select
    set_config('app.stock_kind', ${tag.kind}, true),
    set_config('app.stock_source_type', ${v(tag.sourceType)}, true),
    set_config('app.stock_source_id', ${v(tag.sourceId)}, true),
    set_config('app.stock_ref', ${v(tag.ref)}, true),
    set_config('app.stock_actor', ${v(tag.actorId)}, true),
    set_config('app.stock_note', ${v(tag.note)}, true)`)
}
