# ADR-023 — One shared stock pool for all tills
**Status:** Accepted (2026-12-03). Step 1 (server) done; steps 2–3 to follow.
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

### Step 2 — freshness
Idle tills poll every 5 minutes today; make that about 60 s while the POS is
open. When an online cart takes the last units a till knows of, check live
before refusing.

### Step 3 — clean-up
Wording "left in stock" instead of "left on this device"; remove the "Stock
share" control and the "held" figure from Settings → Devices; update the
Android oversell help text (OTA); drop `device.allocation_percent` and,
eventually, the allowance table.

## Consequences
- No more refusals caused by another till holding stock.
- Two tills selling the same last units while at least one is offline both
  record the sale; the second upload raises an oversell issue for a recount.
- Offline, a till may show stock another till has already sold; the cashier
  finds the shelf empty.
- Settings → Devices still shows a stock share and "held" units until step 3.
  Both are now meaningless; the share setting is ignored.
