# ADR-023 — One shared stock pool for all tills
**Status:** Accepted (2026-12-03). Steps 1–3 built; Android picks up steps 2–3 by OTA.
**Supersedes:** the per-device stock share of the offline sync design
(Android R1, ADR-016 "same per-device stock share"). Everything else in
those designs stays.

## Context
Since October 2026 every registered till (Android, browser, desktop) held its
own share of each product's branch stock, sized by its recent sales or a
percentage set in Settings → Devices. The shares never added up to more than
the stock, so offline tills could never oversell.

In practice tills refused sales the branch could make: "None left on this
device" while another till still held units. With 10 boxes split 50/50, till A
couldn't sell a 6th box. Its online top-up only drew on stock no till held,
which was usually none. Shares also stayed on idle or switched-off tills until
noon the next day. The web POS couldn't sell stock held by tills either. Items
with one or two boxes, which are common in pharmacies, suffered most.

## Decision
All tills in a branch sell from **one pool: the branch's real stock**, less
stock held for cashier-station orders awaiting payment (ADR-021, unchanged).

- **Online:** sales are checked against live server stock. A till learns about
  other tills' sales when it syncs.
- **Offline:** a till sells up to the stock it last downloaded, minus its own
  unsynced sales.
- **On upload, the sale always stands.** If the stock is no longer there,
  because another till sold it or it was written off, the shortfall is recorded
  without a batch and raised as an **oversell** sync issue ("Count the shelf and
  adjust"). This mechanism already existed.

Why accepting this is right: in one branch every till sells from the same
physical shelf. A cashier can't hand over a box that isn't there, so a
recorded oversell means the stock count was wrong (an unrecorded delivery, a
miscount). Stock take fixes that, not a till refusal. This replaces the earlier
rule "never sell more than stock, even offline".

### Step 1 — server only (this change)
- `refreshAllocation` gives each till an allowance equal to the whole pool
  (`poolAllowance` = stock − order holds), and `share` is always 1.
- `/api/sync/allocate` tops up from the whole pool (`poolGrant`).
- `assertStock` (web `/api/sales`, cashier station) no longer subtracts tills'
  allowances, only order holds.
- Installed apps keep working unchanged. They sell min(allowance, local stock),
  and the allowance now equals the stock, so **Android needs no new APK or
  OTA** for the fix.
- The `device_stock_allocation` table and wire format stay for compatibility.

### Step 2 — freshness (built)
- **Migration 049:** `product.stock_changed_at` is bumped by a trigger on any
  `product_batch` change. The product `updated_at` trigger ignores that bump,
  so product rows aren't re-sent after every sale.
- **`/api/sync/pull?pool=1`:** no allowance for the till; from a cursor, only
  products whose stock changed (`stock_mode: "changes"`). `full_stock=1`
  returns the whole list. Tills ask for it at start-up and every 30 minutes,
  in case a slow transaction committed behind their cursor. Measured locally:
  1 stock row instead of 3,464.
- **`/api/sync/stock?ids=…`:** live pool stock (stock − order holds). An online
  till about to refuse a sale checks it and replaces its local figure. This
  replaces the allowance top-up.
- **Tills** (web/desktop, Android) send `pool=1`, sell from local stock alone
  (`sellableQty` ignores allowances) and poll every 60 s (was 5 min) through
  the quiet-till gate, so a sync never interrupts a sale.

### Step 3 — clean-up (built)
- **Wording:** "in stock" / "out of stock" instead of "left on this
  device/computer"; offline refusals say "as of the last sync".
- **Settings → Devices:** the "Stock share" control and "holding N units" are
  gone, and the API no longer reads or writes `allocation_percent`.
- **Help and site copy:** the oversell help text (web and Android), the device
  setup text, and the landing page, FAQ and blog no longer promise "its share
  of the stock / never sells more than you have".
- **Kept for now:** the `device.allocation_percent` column and the
  `device_stock_allocation` table. Old Android bundles still use them until
  the OTA reaches every phone. Drop them in a later migration.

### Rollout
1. **Deploy (migration 049).** Every till stops refusing because of other
   tills straight away (step 1). Web and desktop tills get steps 2–3.
2. **Publish the Android OTA** (JS only, runtime 1.3.0) so phones get pool
   pulls, 60-second freshness and the new wording.

## Consequences
- No more refusals caused by another till holding stock.
- Two tills selling the same last units while at least one is offline both
  record the sale; the second upload raises an oversell issue for a recount.
- Offline, a till may show stock another till has already sold; the cashier
  finds the shelf empty.
- Phones still on the old bundle keep downloading the full stock list every
  5 minutes and selling from a whole-pool allowance until they take the OTA.
