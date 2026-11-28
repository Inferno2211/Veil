# Deviations from the original specification

None of these weaken the cryptography. Most remove dependencies, following the "minimal bloat" instruction.

| Spec | Implementation | Reason |
|---|---|---|
| Room for contacts / key history | One file (`contacts.bin`) with a small fixed binary codec, encrypted and authenticated with the identity's local-data AES-GCM keyset; atomic writes | Removes Room + KSP + SQLite. Contact lists are tiny. The file is unit-tested, and an attacker without the unlocked identity cannot flip "verified" flags. |
| DataStore for non-secret settings | `SharedPreferences` (3 keys: theme, lock timeout, allow-unverified) | Saves a dependency; same guarantees for non-secret values. |
| Navigation Compose | A `SnapshotStateList<Screen>` back stack in the ViewModel | About 10 screens without deep links; avoids navigation + serialization plugin. |
| CameraX + "bundled barcode decoder" | CameraX + ZXing core (`MultiFormatReader`, QR only) | ML Kit pulls Google Play services/transport libraries; ZXing is fully offline and open source. |
| "Payload nonce" field in the public header | Nonce is the first 12 bytes of the Tink AES-GCM output | Follows the spec's own rule: "if library emits nonce internally, do not duplicate or override it". The data key is fresh per container, so nonce reuse is impossible. |
| Separate dedicated inbound activity | One `MainActivity` (singleTask) plus two exported `activity-alias`es ("Encrypt & share", "Decrypt with Veil") | Keeps a single activity as the spec's stack asks, while giving share sheets distinct labels. All inbound URIs are validated in one place and dispatched by magic bytes. |
| WhatsApp-specific share shortcut | Not implemented; generic Android chooser only | The spec allows the shortcut only "if installed and successfully tested", and it has not been tested on a real device. It also avoids a `<queries>` package-visibility entry. |
| Optional scheduled outbox cleanup | Cleanup on every launch + "Clear outbox now" | Avoids WorkManager. Files older than 24 h are removed at the next start. |
| Biometric auth validity window "short / configurable" | Fixed 30 s Keystore validity; keysets unwrapped once per unlock and kept in memory until lock | Simple and robust; the configurable part is the *app lock* timeout (immediately / 30 s / 1 min / 5 min). |
| Multi-recipient (listed as phase 2) | Implemented in v1 (up to 16 recipients) | Same code path as include-self; no extra complexity. |
| Batch manifest (phase 2) | Container version 2: a flat list of files in one encrypted payload, 50 MiB total; not a zip | No archive parser, so no zip bombs or path traversal. Everything is still held in memory, so the app sets `largeHeap`. |
| Text preview (phase 2) | Implemented for `text/*` up to 256 KiB (strict UTF-8) | Trivial and safe. PDF preview remains phase 2. |
| Locking while a system picker/chooser is open | Locking is suspended while an app-launched picker/chooser is in front, with a 5-minute ceiling | Otherwise "lock immediately" would wipe the flow every time the photo picker opens. |
| (Hardening beyond spec) | Unlock always shows BiometricPrompt before unwrapping keys, even if the Keystore key is still inside its 30 s validity window | Otherwise the background lock could be bypassed shortly after an authentication (found on the emulator). |
