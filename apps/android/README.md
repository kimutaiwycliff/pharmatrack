# PharmaTrack Android (native, Kotlin)

The Kotlin + Jetpack Compose rebuild of the Android app (ADR-022). It will
replace `apps/mobile` (Expo) as **version 2.0** of the same app
(`co.ke.pharmatrack.mobile`, same signing key), installed as a normal update.

**Status: Phase 1 (foundations).** Sign-in, device approval, the app shell,
settings and the updater work; selling, stock and the rest are Phases 2–4.
**Never install a `prod` build on a pharmacy's phone yet.** It replaces the
till app with one that can't sell yet.

## Build

Needs JDK 17 and the Android SDK (platform 37.2). No Node, no EAS.

```bash
cd apps/android
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew :core:domain:test          # Kotlin ↔ TypeScript fixture tests
./gradlew assembleBetaRelease        # side-by-side app id co.ke.pharmatrack.mobile.beta
./gradlew assembleProdRelease        # real app id; installs over the Expo app
```

APKs land in `app/build/outputs/apk/<flavor>/release/`. Release versions:
`-PptVersionCode=… -PptVersionName=2.0.0`. The Expo app is at versionCode 29,
so every native build must be higher (the default is 100).

### Signing

Release builds sign with the keystore EAS used for the Expo app, read from
`$PT_KEYSTORE_PROPERTIES` or `~/.pharmatrack-keys/keystore.properties`:

```properties
storeFile=/Users/<you>/.pharmatrack-keys/pharmatrack-upload.jks
storePassword=…
keyAlias=…
keyPassword=…
```

Without that file, release builds fall back to the **debug** key. Those builds
install fine as `beta`, but a `prod` one **cannot** install over the real app.
Check which key a build used:

```bash
~/Library/Android/sdk/build-tools/36.1.0/apksigner verify --print-certs app/build/outputs/apk/prod/release/app-prod-release.apk | grep SHA-256
# must be dfa0c04a32e3d49b5af9e3fe843019654156180c6f1094e641fac2a6b13d0b8a (the live 1.3.0 app)
```

Never commit the keystore or its properties file (`.gitignore` blocks both).

## Shared rules with web (`packages/core/fixtures`)

`packages/core/scripts/export-fixtures.ts` runs the TypeScript core over fixed
inputs and writes JSON. `core/domain` tests must produce the same outputs.
After changing a rule in `packages/core`, run
`pnpm --filter @pharmatrack/core fixtures` and port the change until
`./gradlew :core:domain:test` passes.

## Phase 0 test on a phone

Use a **spare test phone**, not one a pharmacy sells on.

1. Install the current app (1.3.0) from pharmatrack.co.ke and sign in to a demo
   pharmacy. Open a shift. Turn on airplane mode and make one or two sales so
   something is waiting to sync.
2. Install the signed `prod` APK from this folder over it (tap the file, or
   `adb install -r app-prod-release.apk`). Android must offer **Update**, not
   "App not installed" (that would mean the signing key doesn't match).
3. Open PharmaTrack → **Run upgrade check**. Expected:
   - "Installed as an UPDATE over the old app"
   - the four `pharmatrack_*` values "readable" (the cookie/session ones may be
     "not found" if nobody is signed in)
   - "Waiting to sync" showing the sales from step 1.
   Screenshot it. It shows counts only, no secrets.
4. Try the camera scanner on a medicine pack (DataMatrix) and a plain EAN
   barcode, and the server check.
5. To put the phone back: uninstall PharmaTrack and reinstall 1.3.0. The demo
   data on that phone is lost; the step-1 sales were never synced, which is fine
   for a demo pharmacy.
