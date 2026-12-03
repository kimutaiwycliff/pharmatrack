# ADR-025 — Supplier invoices and the Purchases page
**Status:** Accepted (2026-12-03). PR 2 of the purchases, invoices and credit
work. It builds on ADR-024 (stock movement ledger).

## Context
The owner wants purchase orders upgraded into "purchase orders and invoices":
- an invoice number on orders;
- each invoice's items and total;
- stock that reflects it;
- a trail for internal audits.

Before this change:
- No invoice number, date or total was stored anywhere. The delivery screen
  showed an "invoice value" and threw it away.
- Receive stock posted one request per line and kept nothing about the
  delivery as a whole.
- Nothing connected a batch on the shelf to the paper it arrived with.

Decisions taken with the owner (2026-12-03):
- The invoice number is optional when creating an order and **required at
  delivery**, including plain Receive stock.
- The same invoice number from the same supplier is flagged as a likely
  double receive.

## Decision
**One `supplier_invoice` per delivery** (migration 051), with or without a
purchase order:
- supplier (plus a name snapshot), branch, purchase order;
- invoice number and date;
- the total as printed;
- the lines' total, kept in cents, and the count of lines with no cost;
- notes, who received it and when.

**Lines (`supplier_invoice_item`):**
- One per batch: product snapshot, batch number and expiry, packs × units per
  pack = units into stock, cost per pack, line total, and the PO line.
- `product_batch.supplier_invoice_id` links each batch to its invoice.
- Lines are immutable to the app (UPDATE and DELETE revoked). A wrong quantity
  is corrected with a stock adjustment, which the ledger records.

**One code path:** `recordSupplierInvoice()` (`lib/purchasing/invoices.ts`)
runs inside the caller's transaction. It writes the header, then a batch and a
line for each item, tags the stock ledger with
`source_type = 'supplier_invoice'` and the invoice number as the reference,
and writes an audit row. It is used by:
- `POST /api/purchase-orders/:id/receive`, against an order;
- `POST /api/supplier-invoices`, the new Receive stock endpoint. It saves the
  whole delivery in one transaction and replaces the per-line `/api/batches`
  loop on the web.

**Rules:**
- The web must send an invoice number (400 `invoice_number_required`).
- Requests with `x-pt-platform: android` may omit it, because Android apps
  older than this field can't send one. Those deliveries are saved with no
  number, dated today, and flagged "No invoice number". Android's plain Receive
  stock still uses `/api/batches` (no invoice) until the Android release adds
  the field.
- The invoice date can't be in the future.
- Duplicates: the same supplier with the same number (trimmed, case-insensitive)
  returns 409 `duplicate_invoice` with the earlier invoice. The UI asks "Same
  invoice number again?". Confirming sends `confirm_duplicate`, which is
  recorded in the audit trail.
- **Totals check:** the printed total is compared with the sum of the lines,
  shown live while typing, and flagged on the list and detail pages when they
  differ by a cent or more.
- **Corrections:** `PATCH /api/supplier-invoices/:id` changes only the number,
  date, total or notes, and writes `supplier_invoice.edit` with from/to values.
  It needs `purchasing.manage` or `stock.adjust`; the total also needs
  `cost.view`.
- Money is hidden from staff without `cost.view`, as on purchase orders.
  Receivers can still type costs when receiving.

**Screens:**
- The sidebar entry is now "Purchases & invoices" (`/purchase-orders`), with
  two tabs:
  - Orders;
  - Supplier invoices: search by number, supplier or PO; date range; a "Needs
    a look" filter.
- **Invoice page** (`/purchase-orders/invoices/[id]`):
  - header facts, the totals check and notes;
  - each line with where its stock went since: sold, adjusted and left, read
    from the ledger, with a link to the stock card;
  - the history: receipt, corrections, and edits to its batches.
- **Order page:** the supplier invoice number, which can be added or changed
  until the order is received and pre-fills the delivery, plus the list of
  deliveries invoiced against the order.
- **Receive forms:** both the PO delivery panel and Receive stock have an
  invoice block (number, date, total) and save as one invoice.
- **Stock card:** a receipt row links to its invoice.

## Consequences
- Every web delivery has a findable invoice. Any unit traces to it: stock card
  → invoice → order.
- A Receive stock delivery is now all-or-nothing. A failure leaves the whole
  list in place to post again, instead of half-saved lines.
- Old deliveries (before migration 051) have no invoice records. The stock
  card still shows them as rebuilt receipts.
- The Android release should add the invoice block to Android's Receive
  delivery and Receive stock screens. After that, the Android exception can
  go.
