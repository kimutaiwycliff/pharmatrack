# Android 2.0 cut-over runbook

How phones move from the Expo app (1.x) to the native Kotlin app (2.0), how
2.0 releases are published, and how to back out. Background: ADR-022 "Cut-over".

## How a phone moves

1. **Bridge card (1.x).** Phones invited by `android/native/bridge.json` see
   "PharmaTrack 2.0 is ready" on the POS screen and in More. "Update now"
   uploads every pending item first. It then opens the 2.0 APK in the browser.
   1.x can't install an APK itself: it has no install permission, and an OTA
   can't add one. Android installs 2.0 over 1.x because the package and signing
   key are the same, so the app's files are kept.
2. **First launch of 2.0.** Before any screen, 2.0 imports from the 1.x
   database: unsynced and refused sales, local shifts, receipt counters, staff
   roster and PIN lockouts, catalogue and stock, device and sync state, payment
   methods, and printer settings. Sign-in and the device key are read from the
   same secure storage. If the old database can't be read, the till stays
   closed on a "Finishing the update" screen with **Try again**. It never
   starts fresh over unsynced sales. The old database is deleted 30 days later.
   This is covered by `app/src/test/.../LegacyImportTest.kt`.
3. **Updates after that** come from 2.0's own updater
   (`android/native/latest.json`). Phones with **Settings → Early updates** on
   also get `beta.json`.

## Version numbers

| versionCode | Used for |
|---|---|
| ≤ 99 | Expo 1.x (EAS; live was 29) |
| 100–199 | Native development builds; never published |
| **200–899** | **Native 2.x releases** (2.0.0 = 200; +1 every release) |
| 900+ | Reserved for an emergency rollback build of the Expo app |

Android only installs a higher versionCode, so a rollback build must be above
every 2.x release. Keep 2.x below 900.

## One-time setup (owner)

- **Repository secrets** for signing (environment `android-release`):
  - `ANDROID_KEYSTORE_B64`: `base64 -i ~/.pharmatrack-keys/<keystore>.jks`
  - `ANDROID_KEYSTORE_PASSWORD`
  - `ANDROID_KEY_ALIAS`
  - `ANDROID_KEY_PASSWORD`

  The existing `R2_*` secrets are reused. Optionally, add a required reviewer
  to the `android-release` environment.
- **Publish the 1.x OTA that contains the bridge card**
  (`apps/mobile/src/features/upgrade`). It shows nothing until `bridge.json`
  exists, so it can go out ahead of time.

## Publishing a 2.0 release

Actions → **android-native** → Run workflow:

- `version` 2.0.0
- `version_code` 200
- `channel` beta first
- `landing` off

The job:

1. runs the tests;
2. builds and signs the APK;
3. **refuses to publish unless the APK is signed with the live app's
   certificate** (`dfa0c04a…0b8a`);
4. uploads `android/native/v2.0.0/pharmatrack.apk` and the manifest.

To make it the version everyone gets, rerun with `channel` stable. Set
`landing` on when the website's download button should hand out 2.0 to new
installs.

## Rollout stages

Use Actions → **android-bridge** (`version`, `audience`) for each stage:

| Stage | Audience | Move on when |
|---|---|---|
| 0. Our phones | our device ids | Device test script passes (docs/android-testing.md) on a phone **and** a tablet, including an update from 1.x with unsynced sales |
| 1. Friendly pharmacies | 2–3 organization ids | A week with no lost sales, no app-caused sync issues, printers working |
| 2. Everyone | `all` | — then publish stable with `landing` on |

`audience: none` hides the card again at any time. Phones already on 2.0 stay
on it.

Watch daily during stages 1 and 2:
- Platform → tenant health
- Sync issues per pharmacy
- Sales per device compared with the days before
- Devices still on 1.x (`app_version`)

## If something goes wrong

**Prefer fixing forward.** Publish 2.0.(n+1) with the fix. 2.0 phones update
themselves within hours. Set `min_version_code` if the bug can lose data.
Meanwhile, set the bridge audience to `none` so no more phones move.

**Full rollback to 1.x: last resort.**
- *What it is:* a 1.x build at versionCode 900+, installed from the browser
  over 2.0.
- *Sales made on 2.0:* they live in 2.0's own database. 1.x can't see them
  until they're uploaded. So before rolling a phone back, it must sync on 2.0
  (Sync → Sync now, nothing waiting).
- *Receipt numbers:* 1.x continues from its older receipt counters, so it will
  reuse numbers 2.0 already used. Since PR #100 the server keeps such sales
  under a suffixed number (`…-2`) and lists them in Sync issues as "Receipt
  number used twice". Nothing is lost, but expect those issues for a day.
  Before PR #100 they were silently dropped, so **don't roll back against a
  server without it**.

**Rollback drill (stage 0, required).** On a test phone:
1. Sell on 1.x offline and leave the sales unsynced.
2. Update via the bridge.
3. Check the sales upload from 2.0.
4. Reinstall the 1.x APK built at a 900+ versionCode.
5. Confirm it opens, shows the right state, and loses nothing that was
   already uploaded.

Note what happened in this file.
