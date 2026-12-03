# ADR-026 — Sales on credit and Debtors
**Status:** Accepted (2026-12-03). PR 3 of the purchases, invoices and credit
work. It builds on ADR-024 (stock ledger) and ADR-025 (supplier invoices).

## Context
The owner wants "sale by credit" next to cash, M-Pesa and card:
- The owner can turn it on and off.
- It asks for the customer's name and phone number.
- The phone number must be real, with the right number of digits.

Pharmacies already sell this way to regulars, on paper. Without a record, debts
are forgotten, and the drawer doesn't balance when a debtor pays.

Decisions taken with the owner (2026-12-03):
- **Debtors plus repayments**, not just a label on the sale. Cash repayments
  count in the shift drawer.
- **"Sell on credit"** is a role permission: owner, manager and pharmacist by
  default. Cashiers are off.
- **No part-pay**: a credit sale is credit for the full amount.

## Decision
**Setting.**
- `credit` joins the owner's payment methods (`org_settings.settings.payment_methods`).
- It is off by default.
- It never counts as "a way to take money", so it can't be the only method on.
- Turning it on asks for confirmation.

**Permissions** (`packages/core/src/permissions.ts`):

| Permission | What it allows | Default roles | Requires |
|---|---|---|---|
| `pos.credit` | Sell on credit | owner, manager, pharmacist | `pos.sell` |
| `credit.manage` | Open Debtors, record repayments | owner, manager, pharmacist | |
| `credit.write_off` | Write off a debt | owner | `credit.manage` |

**Phone validation** (`keMobileError` / `isValidKeMobile`, core):
- After normalizing, the number must be `+254`, then 7 or 1, then 8 digits.
  That covers Safaricom, Airtel and Telkom.
- `07…`, `01…`, `7…`, `254…` and `+254…` are all accepted, with spaces or dashes.
- Wrong lengths, landlines, foreign numbers and letters are refused with a
  specific message, e.g. "A number starting with 0 has 10 digits; this has 9".
- The same check runs:
  - in the till's Credit dialog;
  - in the shared sale payload builder (web till and Android);
  - on the server.

**Data** (migration 052):
- `sale.payment_method` and `payment.method` accept `credit`. A credit sale
  has one `payment` row, method `credit`, for the total, with nothing tendered.
- `credit_entry` is an append-only ledger. The app may only SELECT and INSERT.
  - Kinds: `sale`, `repayment` (cash or M-Pesa), `write_off`, and `reversal`
    (reserved for when voids exist).
  - Balance = sales − everything else.
  - A `seq` identity orders entries recorded in the same transaction.
  - There is one `sale` entry per sale, so a re-synced offline sale can't
    double a debt.
- `sync_issue.kind` gains `credit_unpermitted`.

**One write path:** `recordCreditSale()` (`lib/credit/ledger.ts`) finds or
creates the customer by phone, links `sale.customer_id` and adds the `sale`
entry.
- Phones are matched on their last nine digits, because older customers were
  saved as `07…` as well as `+254…`.
- New customers are saved as `+254…`.
- It is used by:
  - `POST /api/sales` (online web till and the browser's offline queue);
  - the device sync push (registered web tills and Android).
- **Online:** a seller without `pos.credit` is refused. The error is 422, not
  403, because the browser's offline queue treats 403 as "signed out" and
  would retry forever. With 422 the sale goes to its dead-letter list.
- **Device push:** the goods have already left the shop, so the debt is
  recorded and a `credit_unpermitted` sync issue tells the manager. A payload
  with an invalid customer can only come from tampering, and is rejected.

**Shift cash.**
- A cash repayment is tied to the open shift of whoever records it.
- Expected drawer cash = float + cash sales + cash repayments. This applies to:
  - closing a shift (web and device sync);
  - the live close preview;
  - the shift summary.
- Credit sales add nothing to the drawer.

**Screens:**
- **Till:**
  - A CREDIT button (F11) shows only when the owner turned credit on and the
    seller holds `pos.credit`.
  - The Credit dialog asks for the phone first. With a valid number and a
    connection, it fills in a known customer's name and shows what they owe
    already.
  - The receipt prints "ON CREDIT – TO PAY" and the customer's phone instead
    of "Paid".
  - The cash drawer doesn't open.
- **Debtors** (`/debtors`, sidebar under Sell, shown while credit is on):
  - who owes what, with the total owed;
  - search by name or phone digits;
  - CSV export.
- **Statement** (`/debtors/[customerId]`):
  - every credit sale (opens the sale), payment and write-off, with the
    balance after each;
  - Record payment (cash, or M-Pesa with its code);
  - Write off, with a required reason.
  - A payment or write-off can't exceed the balance. Each one is in the audit
    log (`credit.repayment`, `credit.write_off`) with the balance before and
    after.
- **Reports and dashboard:**
  - credit shows as its own "On credit" channel in the payment mix and daily
    charts;
  - transactions CSV has an `on_credit` column;
  - the dashboard's M-Pesa share is of money actually taken.

## Out of scope
- The cashier station (ADR-021) doesn't offer credit.
- Android has no Credit button or Debtors screen yet. Its sync already
  accepts credit sales. The Android batch release adds them.
- There are no voids or refunds in the app today. When they come, a voided
  credit sale writes a `reversal` entry.
- Credit limits, due dates and SMS reminders to debtors.

## Consequences
- Every credit sale has a named, reachable customer and a balance that only
  changes through audited entries.
- Drawer variance stays honest when debtors pay in cash.
- Revenue still counts credit sales on the day they are made. "Payments
  received" separates them, so takings and money owed don't mix.
