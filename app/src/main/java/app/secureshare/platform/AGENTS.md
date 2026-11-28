# platform — package anchor

> Keep this short: boundaries, entry points, invariants, links.
> Contract: [`AGENTS.md`](../../../../../../../AGENTS.md) sections 4 and 7.

## What this package owns

The edges to Android: input URIs, the share outbox, authentication UI, camera and image decode.
It does **not** own cryptography (`crypto/`) or app state (`Session`).

## Entry points

- `UriReader`: `info`, `readBounded`, `readPrefix`; `ReadError`
- `Outbox` and `ShareIntents` (`Outbox.kt`): encrypted files, FileProvider, chooser
- `AuthGate`: BiometricPrompt with strong biometrics or device credential
- `QrScannerView` (`QrScanner.kt`): CameraX + ZXing
- `Media.kt`: `QrCode`, `SafeImage`, `FileNames`

## Invariants

- Accept `content://` URIs only. All reads have a limit.
- Only ciphertext goes to the outbox. Share intents carry outbox URIs, never original URIs.
- The FileProvider is not exported and serves `outbox/` only (`res/xml/outbox_paths.xml`).
- Decrypted images go through `SafeImage`. It limits the pixels and uses no disk cache.
- All names from a sender or a provider go through `FileNames.sanitize` before display or export.
- `AuthGate.prompt` reports a cancel if the activity cannot show a prompt. Keep this. Without it, the
  caller waits forever.

## Known traps

- Do not delete outbox files when the chooser returns. The receiving app can read them later.
- `Outbox.AUTHORITY` must agree with the manifest.
- `SafeImage.decode` returns `null` for all failures. The UI then shows "no preview".

## Verify

`./gradlew testDebugUnitTest` · device: `./gradlew connectedDebugAndroidTest`.
Test the camera and BiometricPrompt on a real phone.
