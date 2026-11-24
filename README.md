# SecureShare

Offline Android app that encrypts photos and files on your phone so you can send them through
WhatsApp, Telegram, email or any share target, and only the recipients you chose can open them.
No account, no server, no analytics, **no INTERNET permission**. Original bytes are preserved exactly
(no recompression). Both people install the same signed APK.

> Status: MVP. Not independently audited. See [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md).

## How it works
* Each install generates an X25519 (HPKE) key and an Ed25519 signing key. These are Google Tink
  keysets, encrypted at rest under a non-exportable Android Keystore AES-GCM key, optionally bound to
  fingerprint / screen lock.
* Pairing: show your QR (public keys only) or share the `secureshare-id:v1:…` text; the other person
  imports it, then you **compare the 64-hex fingerprint** in person or on a call and mark it verified.
* Sending: a fresh 256-bit key per file encrypts it with AES-256-GCM. That key is HPKE-wrapped for
  each recipient, and the whole thing is signed with Ed25519. Output: `secure-<random>.ssenc`, shared
  as `application/octet-stream`.
* Receiving: SecureShare checks the format by magic bytes, verifies the sender's signature against
  your verified contact, then decrypts in memory and shows a private viewer (zoom/pan for images).
  Nothing goes to the gallery unless you explicitly "Save decrypted copy".

Exact formats: [docs/WIRE_FORMAT.md](docs/WIRE_FORMAT.md). Differences from the original spec:
[docs/DEVIATIONS.md](docs/DEVIATIONS.md).

## Stack
Kotlin 2.4 · Jetpack Compose (BOM 2026.11.01) + Material 3 · AGP 9.5.2 · Gradle 9.9.2 · JDK 17+ (21 used) ·
minSdk 30 (Android 11) · compileSdk 37.2 / targetSdk 37 · Tink Android 1.24.0 · AndroidX Biometric ·
CameraX + ZXing (offline QR). No Room/Hilt/Navigation/ML Kit/Play services.

## Prerequisites
* JDK 17 or newer (`JAVA_HOME` set).
* Android SDK with `platforms;android-37.2`, `build-tools;36.0.0` and `platform-tools`
  (Android Studio installs these, or use `sdkmanager`).
* `local.properties` with `sdk.dir=...` (Android Studio creates it).

## Build & test
```sh
./gradlew assembleDebug            # Windows: gradlew.bat assembleDebug
./gradlew testDebugUnitTest        # JVM unit tests: crypto, codec, storage, golden vectors
./gradlew lintDebug
./gradlew assembleRelease          # R8-minified; signed if configured (docs/RELEASE.md)
./gradlew connectedDebugAndroidTest  # needs a device/emulator
```
Install: `adb install -r app/build/outputs/apk/debug/app-debug.apk`, or copy the APK to the phone.
Use debug builds with **dummy data only**. For real use, build a signed release ([docs/RELEASE.md](docs/RELEASE.md)).

## Project layout
```
app/src/main/java/app/secureshare/
  crypto/    Suite (algorithms), PublicIdentity, PrivateIdentity, ContainerCodec (pure Kotlin wire format),
             Envelope (encrypt/decrypt), KeystoreAead, IdentityStore
  data/      Contacts (codec + encrypted store), Settings
  platform/  UriReader, Outbox + ShareIntents (FileProvider), AuthGate (BiometricPrompt),
             QrScanner (CameraX+ZXing), Media (QR render, bounded image decode, file-name sanitising)
  ui/        MainViewModel, AppRoot, screens
  Session.kt app-scoped unlock state, background auto-lock
app/src/test/  EnvelopeTest, StorageTest, GoldenVectorTest (+ resources/golden/v1, DUMMY keys)
docs/          WIRE_FORMAT, THREAT_MODEL, DEVIATIONS, RELEASE, TESTING
```

## Using it with WhatsApp
* **Send:** Gallery → Share → *Encrypt & share* (or open SecureShare → Encrypt) → tick verified
  recipients → Encrypt & share → choose WhatsApp → **you** pick the chat. WhatsApp sends it as a document.
  SecureShare cannot see or verify which WhatsApp chat you picked.
* **Receive:** tap the document → *Open with* → *Decrypt with SecureShare*. If WhatsApp doesn't offer
  it, use Share → SecureShare, or save the file and use *Open encrypted file* in the app.
  WhatsApp may rename the file; that's fine, because the app checks content, not the name.

## Limitations (short)
25 MiB per file in v1 (no streaming video yet) · each selected item becomes its own `.ssenc` · no
backup/restore: uninstall, data clear or removing the screen lock loses the identity · no forward
secrecy, no revocation · metadata (who, when, size, key IDs) is visible · a recipient can always copy
the plaintext · not audited. Details in [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md).
