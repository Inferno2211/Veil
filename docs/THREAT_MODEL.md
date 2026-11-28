# Veil threat model

Status: design intent for the MVP. **Not independently audited.** Do not rely on it for
high-sensitivity material until it has been reviewed by someone other than its authors.

## Assets
1. Plaintext of files the user chooses to send.
2. Each installation's private keys (X25519 HPKE, Ed25519 signing, local-data AES-GCM key).
3. Integrity of the local contact list (which public key belongs to whom, and whether it was verified).

## What it protects against
| Adversary | Protection |
|---|---|
| Someone who obtains the `.ssenc` attachment (chat backup, cloud copy, forwarded message, compromised messaging server) but not a recipient's private key | AES-256-GCM payload; data key only recoverable via HPKE with a recipient's X25519 private key. |
| Someone who modifies the attachment in transit or storage | GCM tag over payload + full header as AAD; Ed25519 signature over header and payload digest; HPKE `info` binds container, sender and recipient. Any change fails closed before display. |
| Someone who impersonates a contact by sending a file signed with their own key | Sender ID must match a locally stored contact, and the signature is verified with that contact's stored key. Unknown senders are rejected. |
| An attacker who substitutes their own public key during pairing | Out-of-band fingerprint comparison (in person or a recognised voice call). Unverified contacts cannot receive files by default. Key changes are never applied silently. |
| Someone with brief access to an unlocked phone after the app was backgrounded | App locks on background (configurable), drops decrypted previews, and requires BiometricPrompt / device credential again. FLAG_SECURE hides content from screenshots and recents. |
| Someone who copies app storage from a non-rooted device backup | Android backup and device-transfer are disabled; private keysets at rest are encrypted under a non-exportable Android Keystore key (StrongBox / TEE where the device has one). |

## What it does NOT protect against
* Metadata: WhatsApp/Telegram/email still see who talks to whom, when, and approximate file size.
  A bundle hides how many files it holds, but its version byte shows that it is a bundle.
  The container also exposes recipient count and recipient/sender key IDs (linkable across files).
* Original files: gallery originals, cloud photo backups, thumbnails made by other apps.
* Recipients: an authorised recipient can save, export, screenshot (with another camera) or forward plaintext.
* Compromised devices: root, malware with accessibility/overlay powers, a malicious keyboard, or forensic
  tools on an unlocked phone. Private keys are decrypted into app memory while unlocked.
* Forward secrecy: if a recipient's long-term private key is later stolen, all past files encrypted to it
  can be decrypted. Revocation of delivered files is impossible.
* Coercion: someone who can make you unlock the phone can open your files.
* Secure deletion: flash storage and the JVM do not guarantee erasure of deleted data or freed memory.
* Human intent: a valid signature proves possession of the verified signing key, nothing more.

## Key-management decisions
* Private keys are Tink software keysets wrapped by a Keystore AES-GCM key — not hardware-resident
  keys. This keeps the option of a future passphrase-protected backup open. The app reports the
  Keystore security level the platform actually returns; it does not claim the Tink keys are non-exportable.
* With protection on, the Keystore key requires strong biometric or device credential with a 30 s
  validity window and is **not** invalidated by enrolling new fingerprints. Removing the screen lock
  invalidates it permanently: the app then says so and offers an explicit reset — it never silently
  generates a replacement identity.
* No backups in the MVP. Uninstall, "Clear data", device loss or key invalidation means old files are lost.

## Residual risks worth reviewing
* OEM share-sheet and WhatsApp behaviour (renaming, MIME rewriting) is handled by magic-byte
  dispatch, but has not been exercised on physical devices yet.
* Decoder attack surface: decrypted images go through the platform `ImageDecoder` (bounded
  dimensions, software allocator) — only after authentication, so only a *trusted* sender can reach it.
* Sender IDs are 128-bit truncated fingerprints used as lookup hints; authenticity always comes from
  the full stored key, so a collision can cause a rejection but not a forgery.
