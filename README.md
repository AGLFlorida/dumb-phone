# Project: Dumb Phone

Device-owner app per `dumb-phone-spec.md`.

## Build

```sh
export JAVA_HOME=$HOME/.jenv/versions/21
./gradlew testDebugUnitTest      # unit tests
./gradlew assembleRelease        # needs keystore.properties
```

Device tests need an emulator with no accounts. Install both debug APKs, run
`adb shell dpm set-device-owner com.aglflorida.dumbphone/.AdminReceiver`, then
`adb shell am instrument -w com.aglflorida.dumbphone.test/androidx.test.runner.AndroidJUnitRunner`.

## Signing key (once)

```sh
keytool -genkeypair -keystore dumbphone.jks -alias dumbphone -keyalg RSA -keysize 4096 -validity 10000
```

Create `keystore.properties`:

```
storeFile=dumbphone.jks
storePassword=...
keyAlias=dumbphone
keyPassword=...
```

Back both up offline. Without this key the installed app can't be updated.

## Provisioning

Follow the spec's procedure, with:

- Step 5: `adb install app/build/outputs/apk/release/app-release.apk`. Use the release build; debug builds expose app data over ADB.
- Step 6: `adb shell dpm set-device-owner com.aglflorida.dumbphone/.AdminReceiver`
- Step 8: after signing in, install Venmo, Find Hub and Family Link from the Play Store, log into them, and turn on Play Store auto-update.
- Step 11: unlock with a key, tap **Block USB debugging**, then **Lock now**.

## Check on the real phone

- Leave it charging overnight with an app update pending and confirm it installed. This is untested: the emulator has no Play account.

## Maintenance

- App updates: automatic. While the screen is off and the phone is charging, the Play Store is unhidden and installs are allowed; both are blocked again when the screen wakes. Charge it overnight with auto-update on.
- If an app demands an update right away: unlock, **Pause lockdown**, update in the Play Store, **Lock now**.
- Update this app: unlock, **Enable USB debugging for this session**, turn it on in Settings, `adb install -r`. Keep the screen on; screen-off ends the session.
