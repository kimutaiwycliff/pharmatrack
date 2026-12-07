# ADR-022 — Native Android app in Kotlin (replaces the Expo app)
**Status:** Accepted (2026-12-03): Phase 0 started
**Supersedes, when accepted:** the "how" of ADR-013 (Expo/React Native). The
"why" of ADR-013 (a real Android app for printers, scanners, offline selling and
the Play Store) still holds.

## Verdict

**Viable. Worth doing, but only as a parallel rebuild with a tested cut-over.**
Do not do it as a big-bang swap.

- **Technically:** nothing blocks it. The app talks to the server over plain
  REST/JSON with Better Auth cookies. A Kotlin client can send the same
  headers (`expo-origin: pharmatrack://`, `x-pt-device`, `x-pt-platform`), so
  **the server needs no changes** for parity. The hardest native piece, printers
  and scanners (`modules/pt-hardware`, 472 lines), is **already Kotlin** and
  carries over almost as it is.
- **Size:** the APK is **50.2 MB** today (`v1.3.0-29`, measured). A Compose app
  with R8 should land at **about 8–12 MB** (see "Size budget").
- **Update path:** the new app can install as a normal update over the existing
  one only if it keeps the package `co.ke.pharmatrack.mobile` **and is signed
  with the same keystore**. That keystore lives on EAS today and must be
  downloaded first. This is the go/no-go gate in Phase 0.
- **Cost:** this is a big job. The current app is ~40,000 lines of TypeScript:
  50 screens, a sync engine, device lock, hardware and an Offline Edition. Plan
  on **about 12 weeks** of focused work to reach parity on the SaaS app, plus
  2–3 weeks if the Offline Edition moves too.
- **What we give up:** OTA (EAS Update) JavaScript pushes. Every fix becomes an
  APK, so we build our own in-app updater (Phase 1). We also give up sharing
  `@pharmatrack/core` TypeScript with web; that logic gets ported and locked
  together with shared test fixtures. And we give up the iOS option that React
  Native kept open, though it was never used.

## Context: what exists today (measured 2026-12-03)

| Item | Today |
|---|---|
| Stack | Expo SDK 57, RN 0.86 new arch, expo-router, Zustand, drizzle + expo-sqlite, Reanimated 4, gorhom bottom-sheet, FlashList |
| Size | 50,235,940 bytes APK, arm64 only, ProGuard + resource shrinking already on |
| Code | ~40k lines TS/TSX (app/ + src/ + modules/), 50 routes, 28 SQLite tables |
| Shared logic | 79 imports from `@pharmatrack/core` (money, GS1/barcode, ESC/POS receipts, permissions, entitlements, payment methods, device lock, DUR, CSV, units, sync core) |
| Native | `modules/pt-hardware` Kotlin Expo module: BT SPP, USB host, TCP 9100, DLE EOT status, InputDevice scanner events, Sunmi "InnerPrinter" |
| Local data | `files/SQLite/pharmatrack.db`; SecureStore holds the session cookie, device token, device-users (offline PIN verifiers) and session data |
| Updates | JS by EAS Update (runtime 1.3.0); APK by CI's `mobile-android` job → R2 `android/latest.json`. **No in-app APK updater.** |
| Builds | EAS cloud. The free quota has run out before and blocked releases (Oct 2026) |
| Editions | SaaS (`direct-download`, `production`) and Offline Edition (`offline` profile, ADR-014, local repos in `src/repo/*`) |

Pain points this addresses, all recorded in earlier work:
- **Taps dropping** on RN Pressable under the new architecture (PR #30). We
  work around it, but it's a fragile rule every screen must follow.
- **drizzle/expo-sqlite runs synchronously on the JS thread.** Bulk catalogue
  work stalls the UI.
- **Sync only runs while the app is in front** (best-effort background).
- **Size**, which matters on low-storage phones and for downloads over mobile data.
- **EAS dependency** for every native build.

## Decision (proposed)

Build a new native app in **Kotlin + Jetpack Compose** under `apps/android/` on
branch `feat/android-kotlin`. Ship it as **version 2.0.0 of the same app**
(same package, same signing key, higher `versionCode`) so it installs as a
normal update. The Expo app stays in `apps/mobile` and keeps shipping
bug-fix OTAs until cut-over. After that it is kept only for the Offline
Edition until Phase 6 (or permanently, if we decide so).

### Stack

| Concern | Choice | Why |
|---|---|---|
| Language / UI | Kotlin 2.x, Jetpack Compose, **Material 3 (Expressive)** themed with PharmaTrack tokens | First-class Android path; no bridge |
| Navigation | Navigation 3 (or Navigation-Compose type-safe routes if N3 isn't stable at kickoff) + `NavigationSuiteScaffold` / `ListDetailPaneScaffold` | One code path for phone bottom bar and tablet rail/split view |
| Architecture | Single activity, MVVM + unidirectional state (`StateFlow<UiState>`), coroutines/Flow | Simple, testable |
| DI | Hilt (KSP) | Standard, compile-time checked |
| Network | OkHttp + Retrofit + kotlinx.serialization; persistent encrypted cookie jar | Small; same wire format as today |
| Local DB | **Room** (KSP), WAL, FTS4 table for product search; all on `Dispatchers.IO` | Ends JS-thread stalls; migrations are typed |
| Secrets | Android Keystore AES-GCM wrapper (session cookie, device token, PIN verifiers) | Same model as expo-secure-store, so old values can be read once |
| Settings | DataStore (Preferences) | Replaces `kv_store` for non-secret prefs |
| Background | **WorkManager**: periodic sync, expedited sync on reconnect, sync at shift close; AlarmManager for midnight-deadline warnings | Real background sync |
| Camera scan | CameraX + ML Kit Barcode (**bundled** model, works offline on first launch; GS1 DataMatrix, EAN, Code128) | Fast, reliable; ~2.5 MB cost, see size budget |
| Wedge scanners | `dispatchKeyEvent` at activity level + InputDevice detection (port of `HardwareScanCatcher` + pt-hardware) | Already Kotlin |
| Printing | Port pt-hardware transports as-is; port `core/printing` ESC/POS encoder to Kotlin; PDF via `PdfDocument` + `PrintManager`; share via FileProvider | No print library needed |
| Charts | Vico (Compose) or plain `Canvas` for the 7-day bars | Small |
| Images | Coil 3 | Product images |
| Captcha | System WebView sheet loading the same Turnstile check page as today | No change server-side |
| Google sign-in | Phase 1: Custom Tabs + `pharmatrack://` deep link (mirrors today's flow, no server change). Later: Credential Manager + Better Auth `idToken` sign-in (one tap) | |
| Crash reports | Sentry Android SDK → existing GlitchTip DSN | Same dashboard |
| Notifications | NotificationCompat + `POST_NOTIFICATIONS` (sync deadline, call list) | |
| Updates | **Own in-app updater**: read `android/latest.json`, DownloadManager, verify SHA-256, install with `PackageInstaller` session; min-version gate from `/api/mobile/me` | Replaces OTA |
| Build | Gradle version catalog, KSP, R8 full mode, resource shrink, baseline profile | |

**Do not add:** Kotlin Multiplatform, Flutter, a WebView shell, Realm, RxJava,
or any UI kit other than Material 3. The CLAUDE.md "no native mobile app" line
is already superseded by ADR-013; this ADR changes only the framework.

### Module layout

```
apps/android/                      # standalone Gradle build (not a pnpm workspace)
├─ app/                            # Application, MainActivity, nav graph, updater
├─ core/
│  ├─ domain/                      # PURE Kotlin, no Android: money, gs1, units, permissions,
│  │                               #   entitlements, paymentMethods, deviceLock, dur, csv,
│  │                               #   escpos encoder + receipt layout, sync rules
│  ├─ data/                        # Room DB, DAOs, repositories (online + local), outbox
│  ├─ network/                     # Retrofit API, auth/cookie jar, device headers, errors
│  ├─ sync/                        # engine, WorkManager workers, allocation, roster
│  ├─ hardware/                    # port of modules/pt-hardware (printers, scanners)
│  ├─ designsystem/                # theme, tokens, components (Money, StatusBadge, Keypad…)
│  └─ testing/                     # fakes, golden fixtures loader
└─ feature/
   ├─ auth/  pos/  shifts/  sales/  inventory/  products/  purchasing/
   ├─ stocktake/  clinical/ (appointments, call list, prescriptions)
   ├─ insights/ (dashboard, reports)  staff/  settings/  billing/  sync/
```

`core:domain` stays free of Android so it can be unit-tested on the JVM in
milliseconds. It could also move to Kotlin Multiplatform later if iOS is ever wanted.

### Keeping Kotlin and `@pharmatrack/core` in agreement

The Kotlin port of `core` is the biggest risk for silent drift (money rounding,
GS1 parsing, receipt bytes, permission rules). Rule:

1. Add a small script `packages/core/scripts/export-fixtures.ts` that runs the
   TS functions over a fixed list of inputs and writes
   `packages/core/fixtures/*.json` (inputs → expected outputs). Cases: GS1
   strings, KES amounts, unit splits, permission/role/feature matrices, ESC/POS
   receipt bytes (hex), CSV round-trips, DUR pairs.
2. Kotlin tests in `core:domain` load the same JSON and must match exactly.
3. CI runs both. Changing a rule in TS without updating Kotlin fails the build.

### UI / UX direction

Brand: PharmaTrack green (`#15803d`) and the web `--pt-*` tokens mapped into a
Material 3 color scheme. Light, dark and system themes. Dynamic color is off so
the brand stays consistent. Inter or the system font with a tabular-figures
style for money.

- **Adaptive by default.** Phones get a bottom navigation bar, bottom-sheet
  cart and pushed detail screens. Tablets get a navigation rail, POS split view,
  and list-detail panes for products, inventory, staff, sales and purchase orders.
- **POS first.** Search field focused on open. Scanning (camera or wedge)
  adds to cart with a haptic tick and a recently-scanned chip. A 3-item cash
  sale should take about 5 taps. Large cash keypad with quick-cash amounts and
  a big change figure. M-Pesa STK flow with live status. The receipt prints
  or shares automatically.
- **Motion with a purpose.** Shared-element transitions from list to detail,
  predictive back, animated totals. Everything respects the system
  "remove animations" setting.
- **Honest states.** Skeletons while loading, empty states with one action,
  errors in plain language (port of `lib/errors.ts` `userMessage()`), a
  persistent sync status in the POS header, and a NeedsInternet card on
  online-only screens.
- **Accessibility.** 48 dp touch targets, TalkBack labels on every icon
  button, works at 200% font scale, contrast checked in both themes.
- **Optional "more than parity" items** (each cheap natively; pick at kickoff):
  - App shortcuts (long-press icon → New sale / Receive stock / Stock take).
  - Glance home-screen widget: today's sales and sync status (owner/manager).
  - True background sync and end-of-day reminders even when the app is closed.
  - Kiswahili strings (`values-sw/strings.xml`).
  - Sunmi/terminal built-in printer via its SDK in addition to BT "InnerPrinter".
  - Barcode scanning from the camera **while** the cart stays visible (tablet).

### Size budget (estimates, verified in Phase 0)

| Part | Est. (arm64) |
|---|---|
| Compose + Material 3 + Navigation (after R8) | 2.5–3.5 MB |
| OkHttp/Retrofit/serialization, Room, WorkManager, Hilt, Coil | 1.5–2.5 MB |
| CameraX + ML Kit bundled barcode | ~2.5–3 MB |
| Sentry, Vico, our code, resources, fonts | 1–2 MB |
| **Total** | **~8–12 MB** (vs 50.2 MB) |

Because almost nothing is native code, we can ship **one universal APK
covering arm64-v8a and armeabi-v7a** for a few hundred KB. That reaches the
cheap 32-bit Android Go phones the current arm64-only build excludes. Fallback
if size matters more: use the unbundled (Play services) ML Kit model and save
about 2.5 MB, but the first scan then needs Play services and a model download.

## Feature parity checklist

Every row must be ticked on a physical phone **and** a tablet before cut-over.
"Offline" = must work with no connection.

**Start, auth and device**
- [ ] Cold start → session check → "Checking everything" (push, pull, verify) → role routing
- [ ] Email + password sign-in with Turnstile (WebView sheet), errors as today
- [ ] Google sign-in (account not linked → same message as today)
- [ ] PIN sign-in (phone E.164 + 4-digit PIN)
- [ ] Forgot password (opens web reset)
- [ ] Device approval (ADR-018): blocked sign-in → code → approve with PIN here or remotely; polling; expiry
- [ ] `x-pt-device` / `x-pt-platform` on every request; session-device mismatch → signed out with message
- [ ] Switch user offline (roster + local PIN verifiers, 5 tries / 15 min lockout)
- [ ] Subscription gate (trialing/active), plan features, permissions from `/api/mobile/me`, device "used as" limits
- [ ] Sign out (works offline; releases till)

**Selling (offline)**
- [ ] Shift clock-in (opening float) / clock-out (closing cash, variance), shift summary, offline shifts as outbox items
- [ ] Product search (name/brand/GTIN, FTS), quick-add grid, recently scanned
- [ ] Camera scanner (continuous, GS1 DataMatrix fills batch/expiry), wedge scanner, unknown scan → add product
- [ ] Cart: qty stepper, swipe to remove, per-line discount capped by `max_discount_percent`, pack sizes/units, overselling guard against device allocation
- [ ] Payments as owner configured: cash (keypad, quick cash, change), M-Pesa STK (availability check, poll, confirm; offline = manual code marked unverified), card, split; payment-claim box
- [ ] Commit sale + outbox in one transaction; idempotency key; receipt number `BRANCH-DEVICE-seq`
- [ ] Receipt: on-screen, ESC/POS print (BT/USB/LAN/Sunmi, 58/80 mm, auto-print, cash drawer, QR as raster), PDF/WhatsApp share, reprint
- [ ] Sales history + receipt view (server sales and outbox sales)
- [ ] Sync engine: register device, allocate, pull (since, tombstones, paging, pack sizes), push (ordered shift_open, sales, shift_close; per-item results), midnight Nairobi deadline, 21:00 banner, 22:00/23:30 notifications, clock-tamper guard, manager PIN override until 12:00, rejected items kept, Sync screen with "Sync now"/Dismiss
- [ ] Selling lock / sync banners / status bar

**Stock and catalogue**
- [ ] Inventory list (status filters, search ≥ 2 chars, paging, summary counts, all-branches)
- [ ] Batches per product, edit batch, stock adjustment with reasons
- [ ] Receive stock (scan/search, GS1 fill, batch, expiry, qty, cost, supplier; new product inline)
- [ ] Stock take list + count screen (queued offline, post)
- [ ] Products list/detail/new/edit, pack sizes sheet, split unit, delete impact, image upload, barcode label print
- [ ] Categories (two-level, permission gates), Suppliers
- [ ] Catalogue seed/unseed by department
- [ ] CSV inventory import (pick file, map columns, preview, ≤ 2000 rows, per-row results)
- [ ] Purchase orders list/detail/receive, restock suggestions

**Clinical**
- [ ] Appointments (Today/Upcoming/Past, Nairobi day headers, status actions), book/reschedule, recurring next-dose
- [ ] Call list + reminder notifications, contact actions
- [ ] Prescriptions list (tabs, complete/cancel), new prescription with DUR warnings

**Management**
- [ ] Dashboard (KPIs, payment split, stock alerts, 7-day revenue, top products, setup card)
- [ ] Reports (Sales/Inventory/Financial, date range, branch, CSV share)
- [ ] Shift history + shift detail
- [ ] Staff list/manage (role, activate, PIN, resend invite), invite staff
- [ ] Sync issues inbox (open/resolved, resolve with note)
- [ ] Billing (status, plan, countdown, Paystack checkout, history, claim payment)
- [ ] Settings: profile, PIN, password, appearance, this device, organisation, printer & scanner, branch switcher, More menu filtered by capability

**Offline Edition (Phase 6 only):** license screen, first-run setup, local
repos for every screen above, local PIN-only auth.

## Cut-over: getting existing phones onto 2.0 safely

The risk is **unsynced sales on a phone at the moment it updates**. Two layers:

1. **Final Expo OTA (1.3.x "bridge")**, shipped before 2.0 is announced. It
   adds an "Update to PharmaTrack 2.0" card that **forces a full sync first**
   (outbox empty, shift closed or synced). It then downloads the APK from
   `dl.pharmatrack.co.ke` and opens the installer. Phones that can't sync
   don't get the prompt until they can.
2. **First-launch migration in 2.0** (belt and braces). On first run the
   Kotlin app opens the old `pharmatrack.db` read-only and imports any `outbox` /
   `queued_sales` / `local_shifts` rows into its own outbox. It reads the device
   token, session cookie and PIN verifiers from the old SecureStore entries
   (same app UID, same Keystore). Then it renames the old DB and does not delete
   it for 30 days. If the old secrets can't be read, the phone re-registers
   (the server already handles that) and staff sign in again. No sale is lost.

Also:
- `versionCode` must be higher than EAS's auto-incremented value (check
  `eas build:version:get`). `versionName` = `2.0.0`.
- Keep the **same permissions or fewer**, plus `REQUEST_INSTALL_PACKAGES` and
  `POST_NOTIFICATIONS`. The server's `ANDROID_*_MIN_VERSION` checks keep working
  because the app reports `app_version` the same way.
- Roll out in stages: own phones → 2–3 friendly pharmacies (beta channel
  `android/beta.json`) → everyone through `latest.json`.
- Rollback: re-publish the last Expo APK. It is the same package and key, but
  needs `versionCode` above 2.0's, so **reserve a block** (e.g. 2.0 starts at
  `versionCode` = current + 100).

## Build and release

- New CI job `android-native` on GitHub Actions (ubuntu, JDK 17/21, Gradle
  cache). It runs `./gradlew lint testRelease assembleRelease` and signs with
  the keystore from repo secrets (`ANDROID_KEYSTORE_B64`, passwords, alias).
  It uploads to R2 `android/v2.x.y/pharmatrack.apk` with a SHA-256 in
  `latest.json`. **No EAS needed**, so no more quota blocks.
- A beta flavor with `applicationIdSuffix ".beta"` installs **side by side**
  with the production app on the same phone during development.
- Separate debug signing for the beta flavor; the production key is used only in CI.
- `docs/android-testing.md`: the parity checklist above as the device test
  script (with the existing `docs/hardware-testing.md` for printers).

## Phase 0 findings (2026-12-03)

- **Live app:** `co.ke.pharmatrack.mobile`, versionCode **29**, versionName
  1.3.0, targetSdk 36, signing certificate SHA-256
  `dfa0c04a32e3d49b5af9e3fe843019654156180c6f1094e641fac2a6b13d0b8a`.
  Native builds start at versionCode 100.
- **Toolchain pinned:** Gradle 9.8.2, AGP 9.4.1 (built-in Kotlin), Kotlin
  2.4.21, Compose BOM 2026.12.00, Navigation 3 1.2.2 (stable, so we use it),
  CameraX 1.7.0, ML Kit barcode 17.3.0, OkHttp 5.5.1. compileSdk 37.2 (current
  AndroidX requires it), targetSdk 36 (unchanged), minSdk 24.
- **Size, measured:** the spike (Compose + Material 3, CameraX, bundled ML Kit,
  OkHttp, kotlinx.serialization) is **7.0 MB** as one universal arm64 + armv7
  APK with compressed native libraries (11.4 MB uncompressed; split per-ABI
  APKs would be 5.2 / 4.9 MB). ML Kit's native library is most of it (4.9 MB
  arm64 + 3.2 MB armv7 uncompressed); the rest of the stack is ~3.5 MB. Room,
  WorkManager, Hilt, Coil and Sentry will add an estimated 1.5–2.5 MB, so
  **expect ~9 MB at parity**. Decision: universal APK, `useLegacyPackaging`.
- **Old data is readable in principle:** expo-sqlite keeps
  `filesDir/SQLite/pharmatrack.db` (WAL). expo-secure-store keeps
  SharedPreferences `SecureStore`, key `key_v1-<name>`, JSON `{ct, iv, tlen,
  scheme:"aes", usesKeystoreSuffix}`, AES-256-GCM key in AndroidKeyStore at
  `AES/GCM/NoPadding:key_v1[:keystoreUnauthenticated]`. Reader:
  `apps/android/.../legacy/`. It reads a copy, never the original. Still needs
  confirming on a phone (an Android emulator can stand in only if 1.3.0 is
  installed on it signed with the real key).
- **Shared fixtures work:** `packages/core/scripts/export-fixtures.ts` →
  `packages/core/fixtures/{money,phone,barcode}.json` (84 cases). Kotlin
  `Money` and `Phone` match all 68 money/phone cases. A deliberate rounding
  bug fails 3 of 22 `toCents` cases. GS1 is ported in Phase 1 against
  `barcode.json`.
- **Open:** the keystore download from EAS needs the owner. Then: signed
  build, cert check, on-phone upgrade check (apps/android/README.md).

## Phase 1 notes (2026-12-04)

The owner chose to skip the separate on-phone Phase 0 check and test
everything together before cut-over. Built in Phase 1:

- **Sign-in:** till PIN, email + password (Turnstile sheet using the same
  `/app-captcha` page and `ReactNativeWebView.postMessage` bridge), Google
  (Custom Tab → Better Auth's Expo proxy → `pharmatrack://…?cookie=`),
  forgot password, device approval with "approve here".
- **Carry-over by design:** secrets are written in expo-secure-store's own
  format (prefs `SecureStore`, Keystore alias
  `AES/GCM/NoPadding:key_v1:keystoreUnauthenticated`), and the session cookie
  in @better-auth/expo's JSON format under `pharmatrack_cookie`. A phone
  signed in on 1.x stays signed in on 2.0 with its device key, with no
  migration step. Only the SQLite data (outbox, catalogue) needs importing
  (Phase 2/5).
- **Shell:** Navigation 3, adaptive navigation suite, tabs and More menu from
  the same permission/plan rules (fixture-checked), subscription gate, offline
  copy of `/api/mobile/me`, Settings, upgrade check kept as a diagnostics screen.
- **Updater:** its own manifest `android/native/latest.json`
  (`version, versionCode, apkKey, sha256, minVersionCode, notes`), SHA-256
  checked, installed with `PackageInstaller`.
- **CI:** `.github/workflows/android-native.yml` (fixtures current, Kotlin
  fixture tests, data tests, beta build). Release publishing is added at
  cut-over, once the owner adds the keystore secret.

Deviations from the plan above:
- **No Hilt:** a plain `AppGraph` wires a handful of singletons; lighter build.
- **`core:network` + `core:data` are one module** (`core:data`) until it grows.
  Feature screens live in `app/feature/*` packages for now.
- **Room moves to Phase 2** with the sync tables; Phase 1 needs only DataStore.
- **Sentry/GlitchTip waits for a mobile DSN** (none is provisioned yet, the
  same as the Expo app).
- Release APK at the end of Phase 1: **7.4 MB**.

## Phase 5 notes (2026-12-07)

The runbook is docs/android-cutover.md; the device test script is docs/android-testing.md.

- **Bridge installs through the browser.** The Expo app has no
  `REQUEST_INSTALL_PACKAGES`, and an OTA can't add a permission. So the
  bridge card (apps/mobile `features/upgrade`) uploads everything and then
  opens the APK URL. Who sees the card comes from `android/native/bridge.json`
  (`audience`: all, or listed organizations/devices), written by the
  `android-bridge` workflow.
- **The import gates start-up.** `RootViewModel` waits for
  `AppGraph.importLegacy()` before choosing a screen. A phone can no longer
  register again, and so skip the import, while 1.x sales are unimported. An
  unreadable old database blocks with "Finishing the update" instead of being
  skipped. Pre-R1 `queued_sales` go to Needs attention, as 1.x does. Covered
  by Robolectric `LegacyImportTest` against the 1.x schema in WAL mode.
- **Parity added:** 22:00/23:30 sync and 07:30 call notifications
  (WorkManager), PDF receipt share, CSV report share (`csv.json` fixture), an
  Early updates switch (`beta.json`).
- **Release:** `android-native` workflow_dispatch builds, signs, refuses any
  APK not signed with the live certificate, and uploads. versionCodes 200–899
  are for 2.x; 900+ is reserved for an emergency 1.x rollback build.
- **Found and fixed (PR #100):** the server reported a sale whose receipt
  number another sale already held as a "duplicate", so the sale was dropped.
  It is now kept under a suffix (`…-2`) with a `receipt_clash` sync issue. 2.0
  also carries the receipt counters over (tested), so a normal update causes
  no clashes.
- **Not done here:** a baseline profile (generating one needs a device or
  emulator) and the on-device accessibility pass (test script section H).

## Phases

Each phase ends with a **Definition of Done** on a physical phone, not only in
an emulator. Estimates assume one developer working with Claude.

**Phase 0 — Go/no-go spike (≈1 week)**
- Download the keystore from EAS (`eas credentials -p android`) and store it
  safely and in GitHub secrets.
- Build a hello-world Kotlin APK with the same package. Install it **over** the
  current 1.3.0 app on a test phone. It must install as an update, not a
  conflict.
- From that spike, read the old `pharmatrack.db` and one SecureStore value.
- Measure the APK size of an empty Compose + CameraX + ML Kit build.
- Add the TS fixture exporter and the first fixtures (money, GS1).
- **DoD:** in-place upgrade proven, old data readable, size estimate confirmed.
  If the keystore can't be recovered, **stop**: that would force uninstall and
  reinstall for every pharmacy, which changes the whole plan.

**Phase 1 — Foundations (≈2 weeks)**
- Gradle modules, design system and components, theme and tokens, adaptive scaffold.
- Network + auth: cookie jar, email/Turnstile, PIN, Google, device headers,
  device approval, `/api/mobile/me` → permissions/features/subscription gate.
- Room schema v1, DataStore, Keystore secrets, Sentry/GlitchTip, in-app updater.
- `core:domain` port with fixture tests (money, phone, GS1, units,
  permissions, entitlements, payment methods, device lock).
- CI job + beta flavor.
- **DoD:** sign in by every method on a real phone; gates match web for each
  role; beta APK installs from R2 through the updater.

**Phase 2 — Selling core (≈3 weeks)**
- Sync engine + WorkManager, roster, offline PIN switch, deadline/override, Sync and Sync-issues screens.
- Shifts, POS (search, scan, cart, discounts, units, allocation guard), all payment methods incl. M-Pesa.
- ESC/POS port (receipt bytes match fixtures), printer/scanner settings, receipts, sales history.
- **DoD:** a full day in airplane mode (open shift → 30 sales across all payment
  types → close) syncs with zero diffs against the server. Receipts print on the
  real printers from `docs/hardware-testing.md`.

**Phase 3 — Stock and catalogue (≈3 weeks)**
- Inventory, batches, adjustments, receive stock, stock take, products/pack sizes/images/labels,
  categories, suppliers, catalogue seed, CSV import, purchase orders + suggestions.
- **DoD:** receive → sell → adjust → count gives the same numbers on web.

**Phase 4 — Clinical and management (≈1.5 weeks)**
- Appointments, call list + notifications, prescriptions + DUR, dashboard,
  reports + CSV, shift history, staff, billing, all settings.
- **DoD:** every parity checklist row ticked on phone and tablet.

**Phase 5 — Cut-over (≈1.5 weeks)**
- Bridge OTA for the Expo app, first-launch migration, baseline profile,
  accessibility pass, staged rollout, rollback drill.
- **DoD:** at least 3 real pharmacies on 2.0 for a week with no lost sales and
  no unresolved sync issues caused by the app; rollback rehearsed once.

**Phase 6 — Offline Edition on Kotlin (optional, ≈2–3 weeks)**
- Local repositories behind the same interfaces, license check, setup,
  PIN-only auth, `offline` flavor and `offline-release.yml` swap.

**Total to SaaS cut-over: ≈12 weeks.** A rough pace; Phase 0 will sharpen it.

## Risks

| Risk | Mitigation |
|---|---|
| EAS keystore not recoverable | Phase 0 gate; stop before any other work |
| Unsynced sales lost on update | Bridge OTA forces sync + first-launch import of old outbox |
| Logic drift from web (money, GS1, receipts, permissions) | Shared JSON fixtures run in both test suites in CI |
| No OTA, so a bad release hurts more | Beta channel, staged rollout, min-version gate, rehearsed rollback, reserved versionCode block |
| Two Android apps to maintain during the build | Expo app: bug fixes only from Phase 1; new features land in Kotlin first |
| Parity gaps found late | Checklist above drives the work; each phase ends with device testing |
| Offline Edition left on Expo | Deliberate; Phase 6 or keep Expo for it |
| 12 weeks with no new features in the Android app | Decide whether web-first features can wait, or are built twice |

## Decisions (owner, 2026-12-03: "go with your recommendations")

1. **Offline Edition** stays on Expo until the SaaS cut-over is stable;
   Phase 6 is decided after that.
2. **minSdk 24** (Android 7, same as today); one universal APK for arm64-v8a
   and armeabi-v7a.
3. **Camera scanner:** bundled ML Kit model.
4. **Extras beyond parity:** none committed now. Revisit at the end of Phase 4.
5. **Expo app during the rebuild:** bug fixes only. New Android features wait
   for, or are built in, the Kotlin app.
