# ADR-024 — Stock movement ledger and stock card
**Status:** Accepted (2026-12-03). PR 1 of the purchases, invoices and credit work.

## Context
The owner wants to trace how a product's stock got from one number to
another, for internal audits. Today that trace has gaps:

- Sales, Receive stock, CSV opening stock and new stock-take batches leave no
  movement record. Sales can only be pieced together from `sale_item`.
- `stock_adjustment` covers manual adjustments and stock takes only. Changing
  a unit (split-unit) rewrites those rows, and permanently deleting a product
  deletes them.
- Batch edits (number, expiry, cost) are not audited.
- The only history view is the last 50 adjustments in the batches panel.

Supplier invoices (PR 2) and credit sales (PR 3) both need a trustworthy
movement record underneath them.

## Decision
**One append-only table, `stock_movement`, written by the database.**

- **Trigger:** `trg_batch_stock_movement` on `product_batch` (AFTER INSERT,
  DELETE, or UPDATE OF `quantity_remaining`) writes one row per changed batch.
  Each row holds the quantity before, the change and the quantity after, plus
  branch, product, batch number and expiry. Because the database writes it,
  any future code path that touches stock is recorded too.
- **What caused it:** the code making the change calls
  `tagStockChange(db, …)` (`apps/web/lib/stock/ledger.ts`). This sets
  transaction-local settings (`app.stock_kind`, `app.stock_source_type`,
  `app.stock_source_id`, `app.stock_ref`, `app.stock_actor`, `app.stock_note`).
  That is the same `set_config(…, true)` mechanism `withTenant()` uses for
  RLS. An untagged change is still recorded, as `other` (or `delete`).
- **Tagged paths:**
  - sale: web, cashier station and till sync, with the receipt number;
  - purchase order delivery, with the PO number;
  - Receive stock, which now keeps the note it used to discard;
  - CSV opening stock;
  - adjustment, linked to its `stock_adjustment` row;
  - stock take, linked to `stock_count`;
  - unit change;
  - permanent product delete.
- **Append-only:**
  - The app role has SELECT only. INSERT, UPDATE and DELETE are revoked.
  - The trigger runs `SECURITY DEFINER` and copies the batch row the app was
    allowed to change, so it can't write into another tenant.
  - RLS read is org-scoped. The RLS suite checks isolation and that the app
    can't insert, rewrite or delete history.
- **History outlives deletes:** `product_id`, `batch_id` and `branch_id` have
  no foreign keys. Deleting a whole pharmacy (tenant purge) cascades and
  records nothing.
- **Order:** a `seq` identity column breaks ties on `created_at`. Running
  balances order by `(created_at, seq)`.
- **Backfill:** the migration rebuilds every existing batch's history:
  - an opening receipt, sized so the events end at today's quantity;
  - its sale lines;
  - its adjustments and stock takes.

  These rows are marked `backfilled`; the UI labels them "rebuilt". Checked
  locally on 3,023 batches: every batch's movements add up to its quantity,
  and each row's "before" equals the previous row's "after".
- **Batch edits** that don't change quantity (number, expiry, cost) go to
  `audit_log` as `batch.edit`, with from/to values.

**Stock card** (`/inventory/stock-card/[productId]`, from the batches panel;
API `GET /api/inventory/movements`, gated by `products.view`):

- Shows movements newest first. Each row has the change, the batch's
  before → after, the running stock after it (per branch, or all branches)
  and who made it.
- Each row links to its source: a receipt opens the sale, a PO opens the
  order, a stock take opens its count.
- Period summary: opening, added, removed (with the number sold), closing,
  and current stock.
- Filters: date range in Nairobi days, and movement kind. Filters hide rows;
  they never change the balances.
- CSV export of the whole filtered card.

## Consequences
- Every stock change now leaves a permanent, attributable row. Audits can
  follow a product from its first delivery to today.
- One extra insert per batch change. A sale takes 1–2 batches per line, so
  the cost is negligible.
- `split-unit` still rescales `stock_adjustment` (the old view), but the
  ledger keeps the figures in the unit they happened in, plus a
  "Unit changed" row.
- Android receives and adjusts through the same API routes, so its changes
  are recorded and tagged now. No app update is needed for this PR.
- The ledger has a row per batch change, not per sale line. A sale split
  across two batches shows as two rows with the same receipt.
- PR 2 adds supplier invoices as a source (`source_type = 'supplier_invoice'`).
