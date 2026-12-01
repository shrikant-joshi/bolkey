# Install and build Bolkey

## Install on your phone

1. On your phone, open the [latest release](../../releases/latest) and download `bolkey-<version>.apk`.
2. Open the file. If Android asks, allow your browser or file manager to install apps.
3. Open **Bolkey**. A setup guide walks you through four steps:
   1. Turn on Bolkey in Android's keyboard settings.
   2. Switch to Bolkey.
   3. Allow the microphone.
   4. Download an English voice model. Downloads use Wi-Fi only, unless you change that.
4. In any app, tap a text box, then tap the mic and speak. To try other models, open **Settings > Voice models**. Fluid Speech Pro is the most accurate for English.

To add a language, go to **Settings > Languages** and tap **Download**. Then tap the globe key above the keys to switch.

### Updates

Download the new APK from Releases and open it. It installs over the old one and keeps your settings.

## Build it yourself

You need JDK 17 and the Android SDK (platform 35). The Gradle wrapper downloads Gradle.

```sh
cd keyboard
# The speech runtime is not in this repository. Get the same version the app is built against:
curl -fL --create-dirs -o app/libs/sherpa-onnx-2.0.3.aar \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # unit and screenshot tests, no phone needed
```

Install the debug APK with `adb install app/build/outputs/apk/debug/app-debug.apk`.

A debug build is signed with your own debug key, so it cannot install over a release build from this repository. Uninstall one before you install the other.

## Releases (maintainers)

GitHub Actions builds every push and pull request (`.github/workflows/build.yml`). A tag that starts with `v` builds a signed APK and publishes a GitHub release (`.github/workflows/release.yml`).

### One-time setup: the signing key

1. Make a keystore. Keep it and its passwords safe and out of the repository. Every update must be signed with the same key.
   ```sh
   keytool -genkeypair -v -keystore bolkey-release.jks -alias bolkey \
     -keyalg RSA -keysize 4096 -validity 10000
   ```
2. In the repository on GitHub, go to **Settings > Secrets and variables > Actions** and add these secrets:

   | Secret | Value |
   |---|---|
   | `BOLKEY_KEYSTORE_B64` | The keystore as base64: `base64 -w0 bolkey-release.jks` |
   | `BOLKEY_KEYSTORE_PASSWORD` | The keystore password |
   | `BOLKEY_KEY_ALIAS` | `bolkey` (or the alias you chose) |
   | `BOLKEY_KEY_PASSWORD` | The key password |

### Cut a release

1. In `keyboard/app/build.gradle.kts`, raise `versionCode` by one and set `versionName` (for example `0.5.0`).
2. Add a section for that version at the top of `RELEASE-NOTES.md`.
3. Commit, then tag and push:
   ```sh
   git tag v0.5.0
   git push origin main v0.5.0
   ```
4. The release workflow checks that the tag matches `versionName`, runs the tests, builds the signed APK, and publishes the release with that version's notes.
