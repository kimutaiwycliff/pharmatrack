// Stock ledger kinds and row shapes (ADR-024). No database imports: safe for
// client components.

/** What caused a stock change. Mirrors the CHECK on stock_movement.kind. */
export const STOCK_KINDS = ["receive", "sale", "adjustment", "stock_take", "import", "edit", "split", "delete", "other"] as const
export type StockKind = (typeof STOCK_KINDS)[number]

export const KIND_LABEL: Record<StockKind, string> = {
  receive: "Received",
  sale: "Sold",
  adjustment: "Adjusted",
  stock_take: "Stock take",
  import: "Imported",
  edit: "Edited",
  split: "Unit changed",
  delete: "Deleted",
  other: "Other change",
}

export interface MovementRow {
  id: string
  created_at: string
  kind: StockKind
  branch_id: string
  branch_name: string | null
  batch_id: string
  batch_number: string | null
  expiry_date: string | null
  quantity_before: number
  quantity_delta: number
  quantity_after: number
  /** Product stock in scope (one branch, or all branches) right after this row. */
  balance_after: number
  source_type: string | null
  source_id: string | null
  source_ref: string | null
  note: string | null
  actor_name: string | null
  backfilled: boolean
}

export interface MovementSummary {
  /** Stock in scope before `from` (0 when there's no start date). */
  opening: number
  /** Units added within the period (receipts, positive adjustments…). */
  added: number
  /** Units removed within the period (sales, write-offs…), as a positive number. */
  removed: number
  /** opening + added − removed: stock at the end of the period. */
  closing: number
  /** Stock in scope now. */
  current: number
  /** Units sold within the period (part of `removed`). */
  sold: number
}
