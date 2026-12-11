# Dumbphone device-owner app spec

Dec 10, 2026 · @Brandon Shoop

## Purpose and scope

An Android device-owner app that reduces a stock phone to calls, SMS/MMS and contacts. Only a parent holding a registered hardware security key can loosen it. The phone keeps its stock firmware, so carrier features (VoLTE, MMS) keep working as shipped.

**Goals**

- Block installing apps by any route: app store, APK file, Bluetooth, USB.
- Hide every user-facing app outside an allowlist, including all browsers, so links in messages open nothing.
- Block the on-device escape routes: factory reset from Settings, safe mode, extra user profiles, developer options.
- Make the parent's unlock depend on physical possession of a FIDO2 security key, not a guessable or observable secret.
- Keep the lockdown reversible by the parent without wiping the phone.

**Non-goals**

- Custom ROM, root or an unlocked bootloader.
- Remote management. There is no server; all administration happens on the phone, in person.
- Resistance to firmware flashing or hardware attacks. The threat model below assumes the user won't flash firmware.
- Content filtering. With no browser or app store there is nothing to filter.

**Target**: one phone on Mint Mobile, which runs on T-Mobile's network and requires VoLTE. Phone model is still to be decided (see Open questions).

## Threat model

The adversary is the phone's user: clever, with unlimited physical access, familiar with Android Settings, able to watch the parent enter PINs, but not able to flash firmware or run ADB (Android Debug Bridge) tooling. Every on-device route has a block. The one remaining route, a factory reset from recovery mode, leaves an unusable phone rather than an unlocked one.

| Attack | Mitigation | Residual risk |
| --- | --- | --- |
| Install an APK (from a file, MMS attachment, Bluetooth or USB) | `DISALLOW_INSTALL_APPS`, `DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY`, `DISALLOW_BLUETOOTH_SHARING`, `DISALLOW_USB_FILE_TRANSFER` | None known |
| Open a hidden app, or a browser via a link | `setApplicationHidden()` on every launchable app outside the allowlist and on every app that handles http/https links | Some OEM system apps refuse to hide; check per model |
| Factory reset from Settings | `DISALLOW_FACTORY_RESET` | None |
| Factory reset from recovery mode (hardware buttons) | Cannot be blocked. Factory Reset Protection (FRP) ties setup to the parent's Google account; `DISALLOW_MODIFY_ACCOUNTS` stops him removing that account | Phone is unusable until the parent signs in, then must be provisioned again |
| Boot into safe mode | `DISALLOW_SAFE_BOOT` | None |
| Use ADB or developer options | `DISALLOW_DEBUGGING_FEATURES` | None |
| Create a guest or second user | `DISALLOW_ADD_USER` | None |
| Uninstall, force-stop or clear the data of the policy app | Android blocks this for device-owner apps; `DISALLOW_APPS_CONTROL` covers the rest | None |
| Watch the parent unlock | No PIN or password on the phone grants access; unlock needs the physical key | Key storage is the parent's job |
| Take the parent's key | Optional key PIN (FIDO2 user verification); the key blocks the PIN after repeated wrong attempts | Weak if the key PIN is also observed |
| Replay a recorded unlock | Fresh 32-byte random challenge per attempt | None |
| Change the clock to stretch an unlock session | Session timer uses `SystemClock.elapsedRealtime()`, not wall-clock time | None |

**Out of scope**: bootloader unlocking and flashing, hardware attacks, and exploits of unpatched Android vulnerabilities. Keeping security updates current addresses the last of these.

## Architecture

A single Kotlin app, no backend, no network calls. Seven components:

| Component | Responsibility |
| --- | --- |
| `AdminReceiver` (`DeviceAdminReceiver`) | Entry point Android invokes when the app becomes device owner; triggers the first policy apply |
| `PolicyManager` | Applies and removes the restriction set and hidden-app list; idempotent, so reapplying is always safe |
| `PackageWatcher` | Listens for `ACTION_PACKAGE_ADDED`; hides any newly installed or updated launchable app outside the allowlist (system updates can add preinstalled apps) |
| `BootReceiver` | On `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`, reapplies policy and ends any open admin session |
| `KeyAuthenticator` | Talks CTAP2 (Client to Authenticator Protocol 2, the FIDO2 key protocol) to the security key over NFC or USB; enrolls credentials and verifies unlock assertions |
| `CredentialStore` | Stores the relying-party ID, credential IDs, COSE-encoded public keys, labels and signature counters. Holds no secrets |
| `AdminActivity` | Parent UI. Shows only "Unlock with security key" until an assertion verifies |

**Build targets**: `minSdk` 29, so that `DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY` is available; lower it only if the chosen phone runs an older Android version. Sign releases with a dedicated key and back that key up offline. Losing the signing key means the installed app can never be updated, only replaced by provisioning again.

**Rejected alternative**: lock task (kiosk) mode pins the phone to a fixed set of apps. It conflicts with incoming-call screens, notifications and the emergency dialer, and the hide-and-restrict approach reaches the same outcome without fighting the system UI.

## Lockdown policy

The locked state is a fixed set of user restrictions plus an allowlist-based app filter. Everything not explicitly allowed is hidden.

**User restrictions** (all set with `DevicePolicyManager.addUserRestriction()`):

| Restriction | Blocks |
| --- | --- |
| `DISALLOW_INSTALL_APPS` | All app installs and updates by the user |
| `DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY` | Sideloading APK files |
| `DISALLOW_UNINSTALL_APPS` | Removing apps, which could otherwise be used to roll back system apps |
| `DISALLOW_APPS_CONTROL` | Clearing data, force-stopping or disabling apps in Settings |
| `DISALLOW_FACTORY_RESET` | Reset from the Settings menu |
| `DISALLOW_SAFE_BOOT` | Booting into safe mode |
| `DISALLOW_DEBUGGING_FEATURES` | Developer options and USB debugging (ADB) |
| `DISALLOW_ADD_USER` | Guest and secondary user profiles |
| `DISALLOW_MODIFY_ACCOUNTS` | Adding or removing accounts, which protects the parent's FRP account |
| `DISALLOW_BLUETOOTH_SHARING` | Receiving files over Bluetooth |
| `DISALLOW_USB_FILE_TRANSFER` | Copying files from a computer |
| `DISALLOW_MOUNT_PHYSICAL_MEDIA` | SD cards and USB drives |

**App filter.** `PolicyManager` builds the hide list at runtime instead of using a fixed package list, so it adapts to each manufacturer's preinstalled apps:

1. Query every package with a launcher activity (`ACTION_MAIN` + `CATEGORY_LAUNCHER`).
2. Query every package that resolves an `ACTION_VIEW` intent for an `https://` URL. These are the browsers, and they are always hidden.
3. Hide every result from steps 1 and 2 that is not on the allowlist.

**Allowlist** (resolved by role, not hard-coded package name): default dialer, default SMS app, contacts, Settings, clock, the policy app itself, and the emergency information app. Optional entries are camera and calculator (see Open questions).

**Never hidden**, even if they match: telephony and IMS (IP Multimedia Subsystem, which carries VoLTE) services, carrier services, the SIM toolkit, System UI, Android System WebView, and Google Play services. Hiding these breaks calls, MMS or FRP. The filter only acts on packages found in steps 1 and 2, which normally excludes them, but the code should also hold an explicit deny-to-hide list as a guard.

**Left enabled on purpose**: mobile data (MMS requires it), Wi‑Fi, and NFC (the unlock path uses it).

## Hardware-key unlock

The parent unlocks admin mode with a FIDO2 assertion from a registered security key. The phone stores only public keys, so nothing on it can be read or guessed to forge an unlock. Possession of the key, plus a touch or NFC tap, is the whole credential.

**Protocol choice.** The app speaks CTAP2 directly to the key using Yubico's [YubiKit for Android](https://developers.yubico.com/yubikit-android/) `fido` module, which works over both NFC and USB and supports Android API 19 and up. Android's own FIDO path is not used, for two reasons. It depends on Google Play services and binds credentials to a web domain. It has also lacked CTAP2 over NFC, which third-party projects exist to fill ([example](https://github.com/mimi89999/authnkey)). Talking CTAP2 directly avoids both, and the relying-party ID can be any fixed string, such as `dumbphone.local`.

**Alternatives considered**

- YubiKey OTP HMAC-SHA1 challenge-response: simpler, but the shared secret must live on the phone (mitigated by a non-exportable Android Keystore key), and it only works with YubiKeys.
- PIV (smart-card) signature: public-key based like FIDO2, but YubiKey-specific and needs separate PIV setup on each key.

**Enrollment** (during provisioning, before any restriction is applied):

1. `makeCredential` with algorithm ES256 (ECDSA P-256), `rk=false` (non-discoverable, so it uses no resident-key slot on the key) and user presence required.
2. Store the returned credential ID and COSE public key with a label ("Dad key 1").
3. Repeat for a second key. `PolicyManager` refuses to enter the locked state with fewer than two keys enrolled.

**Unlock flow**

1. Parent opens `AdminActivity`. The app generates a 32-byte challenge with `SecureRandom` and computes `clientDataHash = SHA-256(challenge)`.
2. Parent taps the key on the NFC antenna or plugs it into USB-C. The app sends `getAssertion` with `allowList` set to the enrolled credential IDs and user presence required. If key-PIN mode is on, user verification is also required and the app prompts for the key's FIDO2 PIN.
3. The app verifies that the authenticator data's rpIdHash equals `SHA-256(rpId)`, that the UP flag is set (and UV when required), and that the ECDSA signature over `authenticatorData || clientDataHash` checks against the stored public key. A nonzero signature counter must exceed the stored value; a counter that goes backward suggests a cloned key and fails the unlock.
4. On success, an admin session opens for 10 minutes, timed with `elapsedRealtime()`.
5. The session ends on timeout, screen-off, reboot or **Lock now**, and `PolicyManager` reapplies the full policy.

**Admin actions** (available only inside a session): pause the lockdown, unhide a single app, enable USB debugging until the session ends, enroll or remove a key, and release device-owner status. Release requires a second key tap.

**Failure modes**: NFC turned off (the admin screen prompts the parent to enable it from Quick Settings); NFC antenna position varies by model; a phone without NFC must use a USB-C key; non-YubiKey FIDO2 keys speak the same protocol but are untested with YubiKit. Failed attempts are logged locally and need no lockout, since there is no secret to brute-force.

## Provisioning procedure

Provisioning takes one sitting with the phone connected to the workstation. Order matters: keys and the FRP account come before restrictions, and the debugging block comes last.

1. Check the phone's IMEI (`*#06#`) with Mint's compatibility checker. On stock firmware with the Mint SIM, confirm that outgoing and incoming calls, SMS, and group/picture MMS all work.
2. Install every available OS and security update.
3. Factory reset. Complete setup **without** signing into any account, including manufacturer accounts such as a Samsung account. Android only accepts a device owner on a phone with no accounts.
4. Enable developer options and USB debugging.
5. `adb install dumbphone.apk`
6. `adb shell dpm set-device-owner com.yourname.dumbphone/.AdminReceiver`
7. In the app, enroll two security keys.
8. Sign into the parent's Google account. This arms FRP; it must happen before `DISALLOW_MODIFY_ACCOUNTS` is applied.
9. Review the computed hide list in the app, adjust the allowlist, and apply the lockdown with `DISALLOW_DEBUGGING_FEATURES` deferred.
10. Run the test plan, excluding the destructive recovery-reset test.
11. Apply `DISALLOW_DEBUGGING_FEATURES`. ADB is now closed until an admin session reopens it.

## Maintenance, updates and recovery

Routine changes all go through a key-unlocked admin session; only losing every enrolled key forces a wipe.

| Situation | Procedure |
| --- | --- |
| OS or security update | Leave system updates automatic. `PackageWatcher` hides any new launchable app. After a major Android version upgrade, rerun the non-destructive tests |
| Update the policy app | Unlock, enable USB debugging for the session, `adb install -r` an APK signed with the same key, lock |
| Unhide an app temporarily | Unlock, unhide, lock. The app is hidden again when the session ends unless it is added to the allowlist |
| One key lost | Unlock with the backup key, remove the lost credential, enroll a replacement |
| All keys lost | Reset from recovery mode, pass FRP with the parent's Google account, provision from step 1 |
| Phone reset by the user from recovery | Same as above. The phone stays unusable until the parent signs in |
| Retire the lockdown | Unlock, choose **Release device owner** (`clearDeviceOwnerApp()`) and confirm with a second tap, then uninstall the app normally |

## Test plan

Run these after provisioning and after every major OS upgrade. The recovery-reset test wipes the phone, so run it once before handing the phone over and provision again afterward.

**Core function**

- [ ] Outgoing and incoming calls connect over VoLTE (LTE or 5G indicator stays up during the call)
- [ ] SMS sends and receives
- [ ] Group MMS and picture MMS send and receive
- [ ] Emergency dialer opens from the lock screen (do not place a test call to 911)

**Lockdown**

- [ ] Tapping an https link in a text opens nothing
- [ ] An APK received by Bluetooth, MMS or USB cannot be installed
- [ ] Factory reset in Settings is unavailable
- [ ] Holding power-off to reach safe mode does nothing
- [ ] Developer options cannot be enabled
- [ ] A guest or new user cannot be added
- [ ] The parent's Google account cannot be removed
- [ ] The policy app cannot be force-stopped, cleared or uninstalled
- [ ] Policy survives a reboot

**Unlock**

- [ ] Key 1 unlocks over NFC; key 2 unlocks over USB-C
- [ ] An unenrolled FIDO2 key is rejected
- [ ] The session relocks after 10 minutes, on screen-off and on reboot
- [ ] Moving the wall clock backward does not extend the session

**Destructive (once)**

- [ ] Recovery-mode reset ends at the FRP prompt for the parent's account

## Open questions

- [ ] Phone model and Android version. These set `minSdk`, which manufacturer apps need hiding, and where the NFC antenna sits.
- [ ] Which security keys? YubiKeys are the tested path; another brand's FIDO2 key needs a compatibility test.
- [ ] Require the key's FIDO2 PIN in addition to a tap, or tap only?
- [ ] Keep the camera, and with it the photo gallery that picture MMS uses?
- [ ] Which SMS app? Google Messages adds RCS (Rich Communication Services) chat and may include AI assistant features. The stock AOSP messaging app, where the phone has one, is plainer.
- [ ] Is location sharing or a find-my-phone feature needed? That would require keeping Google's Find Hub service working.

## Sources

- [Yubico Mobile SDK (YubiKit) for Android](https://developers.yubico.com/yubikit-android/)
- [Authnkey: CTAP2-over-NFC credential provider for Android](https://github.com/mimi89999/authnkey)
- [Mint Mobile: will Mint work for me](https://www.mintmobile.com/help/how-do-i-know-if-mint-mobiles-service-will-work-for-me/)
