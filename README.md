<div align="center">

# Veil

**Private photos and files over any chat app.**
End-to-end encrypted on your phone · offline · no account · no servers · no internet permission

`Android 11+` · `Kotlin` · `Jetpack Compose` · `Google Tink` · `GPL-3.0`

</div>

---

Veil encrypts photos, videos and documents **on your phone** before you send them through
WhatsApp, Telegram, Signal, email or anything with a share button. The chat app only ever carries
an unreadable `.ssenc` file. Your contact opens it in Veil on their phone, which checks that it really
came from you and wasn't modified, and shows it in a private viewer.

- 🔒 **Only the people you choose can open it.** Leaked attachments, chat backups and cloud copies stay locked.
- ✍️ **Every file is signed.** Veil rejects files from unknown senders and any file changed in transit.
- 📴 **Fully offline.** The app has no internet permission. No accounts, servers, analytics or ads.
- 🖼️ **Bit-exact.** No recompression: the decrypted file is identical to the original.
- 🫥 **Private viewer.** Screenshots are blocked, nothing is written to disk, and the app auto-locks with fingerprint / PIN.

> **Status:** early release (v0.3). **Not independently audited.** Read the
> [threat model](docs/THREAT_MODEL.md) before trusting it with anything sensitive.

## How it works (short version)

Each phone generates an **X25519** encryption key pair and an **Ed25519** signing key pair. You
pair with someone once by scanning their QR code and comparing a fingerprint. To send a file, Veil
encrypts it with **AES-256-GCM** under a fresh random key, wraps that key for each recipient with
**HPKE (RFC 9180)**, and signs the result. All cryptography comes from [Google Tink](https://developers.google.com/tink).

📖 Plain-language walkthrough: **[docs/HOW_IT_WORKS.md](docs/HOW_IT_WORKS.md)**
📐 Exact byte format: [docs/WIRE_FORMAT.md](docs/WIRE_FORMAT.md)

## Install

Veil isn't on the Play Store. Install the APK directly:

1. Download `Veil-<version>.apk` from the [Releases](../../releases) page on your phone.
2. *(Recommended)* Check the SHA-256 checksum published with the release, using any "hash checker" app.
3. Open the APK. Android will ask you to allow installs from your browser or file manager; allow it, then tap **Install**.
   Play Protect may warn about an unknown app; choose **Install anyway**.
4. To update later, install the new APK **over the top**. **Never uninstall to update**: uninstalling
   deletes your keys, and files sent to you before can no longer be opened.

Both people need Veil installed.

## Quick start

1. **Open Veil → Get started.** Keep "Lock with fingerprint / screen lock" on.
2. **Pair (both directions):** one person opens **My identity** (shows a QR), the other goes to
   **Contacts → Scan QR**. Give the contact a nickname and **compare the 16-group fingerprint** with them:
   in person, on a call, or over a chat you trust. Tap **They match**. Then swap roles.
3. **Send:** in your gallery tap **Share → Veil & share**, or use **Veil photos & videos** in the app.
   With several items, leave **Send as one file** on to get a single document.
   Pick the recipient, then **Encrypt & share** and choose WhatsApp (it is sent as a document), or
   **Encrypt & save to device**.
4. **Receive:** tap the document in WhatsApp → **Open with Veil**. If WhatsApp doesn't offer that,
   use **Share → Veil**, or save the file and use **Open a veiled file** in the app.

> Veil can't see or check *which* WhatsApp chat you pick; it only guarantees that nobody except the
> recipients you selected in Veil can open the file.

## Limitations

- 25 MiB per file (no streaming encryption for large videos yet). Several files can go into one `.ssenc`
  of up to 50 MiB in total, which needs Veil 0.3 or later to open; otherwise each item becomes its own file.
- **No backup or recovery.** Uninstalling, clearing app data, losing the phone, or removing the screen lock
  loses your keys and access to old files.
- Metadata stays visible: the chat app sees who, when and roughly how big. Recipient/sender key IDs in the
  file header can link files to the same people.
- No forward secrecy and no revocation of files already delivered.
- A recipient can always save or photograph what you sent. A rooted or compromised phone can't be protected.

## Build from source

**Requirements:** JDK 17+, Android SDK with `platforms;android-37.2` and `build-tools;36.0.0`
(Android Studio installs these), and a `local.properties` with `sdk.dir=…` (Android Studio creates it).

```sh
git clone <this repo> && cd veil
./gradlew assembleDebug          # debug APK: app/build/outputs/apk/debug/
./gradlew testDebugUnitTest      # crypto, format, storage and golden-vector tests
./gradlew lintDebug
./gradlew connectedDebugAndroidTest   # needs a device or emulator
```
On Windows use `gradlew.bat`. Install with `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

Signed release builds are covered in **[docs/RELEASE.md](docs/RELEASE.md)**. Keep your signing key out of the repo.

### Project layout

```
app/src/main/java/app/secureshare/
  crypto/    format + algorithms (pure Kotlin where possible): PublicIdentity, ContainerCodec,
             Envelope (encrypt/decrypt), KeystoreAead, IdentityStore
  data/      encrypted contacts store, settings
  platform/  content URIs, FileProvider outbox, BiometricPrompt, CameraX + ZXing QR, safe image decode
  ui/        Compose screens, theme, ViewModel
app/src/test/        unit tests + golden vectors (DUMMY test keys only)
app/src/androidTest/ on-device tests (real Keystore, FileProvider, image-bomb limits)
docs/                ARCHITECTURE, DEVELOPMENT, HOW_IT_WORKS, WIRE_FORMAT, THREAT_MODEL, TESTING, RELEASE, DEVIATIONS
```

The internal package/application ID is `app.secureshare` and the format identifiers use
`SSENC` / `secureshare-id`, because the project started as "SecureShare". They're kept so existing
installs keep updating and existing files keep opening.

**Dependencies, deliberately few:** AndroidX (Compose, Activity, Lifecycle, Biometric, Fragment, CameraX),
Google Tink, ZXing core. No Firebase, Play Services, ML Kit or analytics.

## Contributing & security

Issues and pull requests are welcome; see [CONTRIBUTING.md](CONTRIBUTING.md).
**Please report security problems privately**, as described in [SECURITY.md](SECURITY.md), not in public issues.
Any change to the cryptography or file format needs a new format version and updated golden vectors.

## License

[GPL-3.0](LICENSE). You may use, study, modify and share Veil; distributed modified versions must
also be released under the GPL-3.0 with their source code.
