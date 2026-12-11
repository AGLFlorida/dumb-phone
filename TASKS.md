# Tasks

Source: `dumb-phone-spec.md`. Worked in order.

## Decisions
- Phone: Google Pixel. `minSdk` 29.
- Application ID: `com.aglflorida.dumbphone`.
- Key PIN: toggle, default off.
- Allowlist additions: camera, gallery, calculator, Venmo, Gmail, Find Hub, Family Link. SMS: the phone's default app.
- App updates: Play Store and installs are unblocked only while the screen is off and charging (departs from the spec).

## List
- [x] 1. Project scaffold: Gradle wrapper, manifest, empty app builds
- [x] 2. Policy core: restriction set, app filter, allowlist, `PolicyManager` (+ unit tests)
- [x] 3. `CredentialStore` and assertion verification (+ unit tests)
- [x] 4. Admin session timer (+ unit tests)
- [x] 5. `AdminReceiver`, `BootReceiver`, `PackageWatcher`
- [x] 6. `KeyAuthenticator`: CTAP2 over NFC/USB with YubiKit
- [x] 7. `AdminActivity`: setup, unlock, admin actions
- [x] 8. Emulator verification as device owner
- [x] 9. Release signing config and provisioning/test docs

## Needs real hardware (parent)
- Provisioning procedure and the spec's test plan (VoLTE, MMS, NFC/USB keys, recovery reset).
