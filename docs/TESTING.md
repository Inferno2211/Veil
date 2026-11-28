# Testing

## Automated
| Suite | Where | Covers |
|---|---|---|
| `EnvelopeTest` (23) | JVM | Round trip with byte-exact SHA-256; fresh ciphertext per run; no name/MIME in the public bytes; multi-recipient + include-self; wrong recipient; unknown sender; sender impersonation; every header bit flip and sampled payload/trailer flips; truncation and trailing bytes; unsupported version/suite; malformed counts/lengths/flags; empty file; 3 000-case fuzz; strict inner parsing (invalid UTF-8, mime control chars); identity text import validation (bad base64, wrong length, zero keys); bundles (round trip, version-byte swap, tampering, strict parsing, size limits). |
| `StorageTest` (9) | JVM, fake Keystore | Identity persist/reload, no implicit overwrite, re-wrap deletes the old key, invalidated key reported (not regenerated), tampered/truncated identity file, no private key bytes in clear, encrypted contacts (wrong key / bit flip rejected), contact codec garbage, export-name sanitising (path traversal, RTL override, control chars, length); an unreadable contacts file is kept and never overwritten. |
| `GoldenVectorTest` | JVM | Checked-in v1 and v2 containers (DUMMY keys) still decrypt. |
| `DeviceCryptoTest` | Device/emulator | Real Android Keystore wrap/unwrap + reported security level, 1 MiB envelope round trip, deleted Keystore key ⇒ `KeyInvalidatedException`, a 50 MiB bundle round trip inside the app heap, FileProvider serves exact bytes, bounded image decode incl. a 3.6-gigapixel PNG header bomb. |

Run: `gradlew testDebugUnitTest` and `gradlew connectedDebugAndroidTest`.

## Emulator end-to-end run (Android 16 x86_64, release build minified with R8, 2026-11-25)
Driven with `adb` + `uiautomator`. Results:
- [x] Onboarding → identity created (Tink + Keystore under R8); My identity shows QR + fingerprint.
- [x] FLAG_SECURE: `screencap` while the fingerprint screen is open is fully black.
- [x] Encrypt via system file picker (correct name/size) with include-self → `secure-<hex>.ssenc` in outbox.
- [x] Host-encrypted file (`HostEncryptTool`, golden alice key) opened via picker → **Unknown sender** rejected →
      *Import sender's identity* → paste → save → auto-retry → image preview → *Save decrypted copy* (plaintext
      warning shown) → **SHA-256 of export = original**.
- [x] Tampered container (1 bit flipped) → "Authentication failed", nothing shown.
- [x] In-place upgrade (`adb install -r`) keeps identity (same fingerprint) and encrypted contacts.
- [x] With a device PIN: protection toggle re-wraps under an auth-bound key (PIN prompt); background with
      "Immediately" → locked; cold start → locked; unlock requires the prompt even inside the 30 s Keystore window.
- [x] Screen lock removed → "key permanently invalidated" screen; reset only after explicit confirmation.
- [x] Sandbox after encrypting: only `identity.bin`, `outbox/secure-*.ssenc`; `cache/` empty; no PNG bytes anywhere.
- [x] Logcat: no file names, identity text or content URIs from the app process.
- [x] Merged release manifest: permissions = CAMERA, USE_BIOMETRIC, USE_FINGERPRINT (+ AndroidX's self-scoped
      receiver permission); no INTERNET; exported = MainActivity + 2 share/open aliases (+ ProfileInstallReceiver, DUMP-protected).

Bugs the emulator run found and fixed:
1. Activity Result crash ("Can only use lower 16 bits for requestCode") — biometric 1.1.0 pulled an old
   `androidx.fragment`; now pinned to fragment 1.9.1.
2. Identity reported unreadable after app restart/upgrade — Tink key managers were not registered before parsing
   keysets in a fresh process (unit tests shared one JVM, so they missed it). `IdentityStore` now registers first.
3. App lock bypass within the 30 s Keystore auth-validity window — unlock now always shows BiometricPrompt first.
4. With the screen lock removed, unlock never reached the Keystore to discover invalidation — now handled.
5. Checkbox/switch rows only toggled on the small control — whole rows are now toggleable.
7. (Found on a real phone, v0.1.0) Unlock button stuck greyed out after reopening from background or sharing into a
   locked app: BiometricPrompt silently drops authenticate() before the activity is resumed. Now the auto-prompt waits
   for RESUMED, AuthGate reports that case as a cancel, and the Unlock button is never disabled. Verified on the
   emulator: reopen from background (3 rounds), cancel then tap Unlock, and a share intent into a locked app.
6. Contact file saved as `.sscontact.txt` (text/plain) — now `application/octet-stream`.

Not testable on the emulator: shell-granted MediaStore URIs (adb cannot grant them, so the "Encrypt & share" alias
was exercised only via the in-app picker), real WhatsApp, QR scanning with a camera, biometrics, StrongBox/TEE.

## Emulator run for multi-file bundles (Android 16 x86_64, debug build, 2026-11-28)
`FLAG_SECURE` was removed from the test APK only, to allow screenshots.
- [x] Four photos → "Send as one file" → one `.ssenc` (include-self) → saved.
- [x] Opened as "1 of 4"; swipe forward and back; stops at the last item.
- [x] "Save this one" and "Save all 4": SHA-256 of each file equals the original.
- [x] Single photo still works and has no bundle toggle.
- [x] Background with a preview open ⇒ locked; preview gone after unlock.
- [x] Save picker left open past 5 minutes ⇒ nothing written, "Veil locked before saving" shown.
- [x] Corrupt `contacts.bin` ⇒ warning; "Start a new contact list" keeps the old bytes under a new name.
- [x] `DeviceCryptoTest` (4), including a 50 MiB bundle with a 576 MB large heap.

After the review fixes, rechecked: both viewer layouts; a lock during "Save as" removes the empty
placeholder, and leaves an existing file chosen for overwrite untouched.

Not tested: pinch zoom inside the pager, sharing a bundle through a chat app, a real phone,
the release (R8) build on a device, dark theme.

## Emulator run for 0.4.0 (2026-11-28, debug build without FLAG_SECURE)
- [x] Text note: typed, encrypted, opened; the draft is empty after leaving the screen.
- [x] Camera: two photos in memory, no file in `files/` or DCIM before encryption; sent as one bundle.
- [x] Full screen: opens on tap, swipe, double-tap zoom, Back closes it only.
- [x] Lock with a note draft or a photo on screen: both are gone after unlock.
- [x] Signed 0.4.0 installed over 0.2.0/0.3.0 on a real phone and launches. Features not yet tried by hand there.

## Manual checklist (needs two physical phones — not yet done)
- [ ] Both phones: create identity with protection on; check Settings → Keystore level.
- [ ] Pair both ways via QR scan; compare fingerprints aloud; mark verified.
- [ ] Send JPG, PNG, HEIC, PDF and a small video via WhatsApp **as document**; on the receiver, decrypt and
      compare SHA-256 of the saved copy with the original (`sha256sum` / `certutil -hashfile`).
- [ ] Gallery → Share → *Encrypt & share* with 1 item and with several items.
- [ ] WhatsApp receipt: tap document → *Open with*; fallback Share → Veil; fallback save + *Open encrypted file*.
- [ ] Telegram/email as other generic targets.
- [ ] Cancel mid-encryption; rotate the screen during each flow; kill the process during a share (`adb shell am kill app.secureshare`) and reopen.
- [ ] Lock: background the app with "Immediately" and 30 s; preview must disappear; recents shows a blank card.
- [ ] Remove screen lock on a test phone ⇒ app reports the identity is unrecoverable and only resets on explicit confirmation.
- [ ] Changed contact key: re-import a reset phone's identity under the same nickname ⇒ warning, archive, re-verification required.
- [ ] Unknown sender ⇒ rejected; import the contact ⇒ *Retry* works.
- [ ] Low disk space, 25 MiB+ file (rejected with message), cloud-only Google Photos item.
- [ ] `adb shell run-as app.secureshare ls -R` — only `identity/identity.bin`, `contacts.bin`, `outbox/*.ssenc`, prefs; no plaintext; `cache/` empty.
- [ ] `adb logcat | grep -i secureshare` — no file names, URIs or keys.
- [ ] `adb backup` / device transfer excludes app data.
- [ ] Upgrade: install a higher `versionCode` with `adb install -r`; old files still decrypt.
