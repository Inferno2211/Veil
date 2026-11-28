# How Veil works

A plain-language explanation of Veil's design, written to be read on its own (paste it into any
chat or doc). The exact byte layouts are in [WIRE_FORMAT.md](WIRE_FORMAT.md) and the security
assumptions are in [THREAT_MODEL.md](THREAT_MODEL.md).

---

## 1. The problem

You want to send a private photo or document to someone over WhatsApp, Telegram or email.
WhatsApp already encrypts messages in transit, but the file still sits in plain form on both
phones, in chat backups (often on Google Drive or iCloud), in forwarded copies, and in any
cloud sync. Anyone who gets one of those copies sees the file.

**Veil encrypts the file on your phone before it ever touches the chat app.** The chat app only
carries an opaque `.ssenc` blob. Only the people you chose, on their own phones with Veil
installed, can turn it back into the original file, and Veil can prove who sent it and that
nobody changed it. There is no server and no account, and the app has no internet permission
at all.

## 2. Each phone has two key pairs

When you first open Veil it creates two **public/private key pairs** on your phone:

| Key pair | Algorithm | What it's for |
|---|---|---|
| Encryption keys | **X25519** (elliptic-curve Diffie-Hellman) | Others use your *public* key to lock a file for you; only your *private* key can unlock it. |
| Signing keys | **Ed25519** (elliptic-curve signatures) | You sign every file you send with your *private* key; others check the signature with your *public* key. |

The **private** keys never leave the phone. The two **public** keys together form your
**identity**: a 70-byte blob that is safe to share with anyone. It's what the QR code on the
*My identity* screen contains (as text like `secureshare-id:v1:…`).

### Fingerprints

Your identity is hashed with **SHA-256**, giving a 64-hex-character **fingerprint**, shown as 16
groups of 4 (e.g. `E299 2C43 56B2 …`). If two people see the same fingerprint for the same
contact, they are talking about the same keys.

## 3. Pairing: why you compare fingerprints

Before you can send to someone, you import their public identity by scanning their QR code,
pasting their text, or opening their contact file. Then you **compare fingerprints with them**:
they read theirs aloud from their own phone, or send it over a channel you trust, and you check
that it matches what you imported.

Why bother? Without this step an attacker in the middle could hand you *their own* public key
while pretending to be your friend. You would then be encrypting files for the attacker. The
fingerprint check is what rules this out, and it is the one step only humans can do. That's why
Veil won't send to an unverified contact by default.

If a contact's key ever changes (new phone, reinstalled app), Veil does **not** silently accept
it. It warns you, keeps the old key archived, and asks you to verify again.

## 4. Sending a file (envelope encryption)

Encrypting a file directly with each recipient's public key would be slow and awkward for large
files, so Veil uses the standard **envelope encryption** pattern: lock the file with a one-time
key, then lock that key separately for each recipient.

```
 your photo ──► AES-256-GCM (with a fresh random key K) ──► encrypted photo
                                       │
                 K ──► HPKE for Alice ──┼──► "wrapped K" for Alice
                 K ──► HPKE for Bob   ──┘──► "wrapped K" for Bob
 header + encrypted photo ──► Ed25519 signature with YOUR signing key
```

Step by step:

1. **Fresh file key.** Veil generates a random 256-bit key `K` from the system's secure random
   number generator. A new `K` is made for every file and used exactly once.
2. **Encrypt the file.** The file's exact bytes, plus its original name and type (hidden
   inside), are encrypted with **AES-256-GCM** under `K`. GCM is *authenticated* encryption:
   besides hiding the data, it adds a tag that fails to verify if even one bit is changed.
3. **Wrap the key for each recipient.** `K` is encrypted separately for every recipient using
   **HPKE** (Hybrid Public Key Encryption, RFC 9180), with the suite
   X25519 + HKDF-SHA256 + AES-256-GCM. HPKE generates a throwaway key pair, does a
   Diffie-Hellman exchange with the recipient's public X25519 key, derives a shared secret, and
   uses it to encrypt `K`. Only the recipient's private key can redo that exchange and recover
   `K`. Each wrapped key is 80 bytes. If you tick *Include myself*, you are simply one more recipient.
4. **Bind everything together.**
   - Each HPKE wrap is tied to this specific file: the file's random ID, the sender and the
     recipient are mixed into the HPKE "info" input, so a wrapped key can't be cut out and
     pasted into a different file.
   - The whole public header (version, recipient list, wrapped keys, sizes) is fed into AES-GCM
     as "associated data". Changing any header byte makes decryption fail.
5. **Sign.** Veil signs the header plus a SHA-256 hash of the encrypted payload with your
   **Ed25519** private key. This proves the file came from you, and that nobody, not even
   another recipient, modified it.
6. **Output.** Header + encrypted payload + 64-byte signature are written to a file called
   `veil-<random>.ssenc`, which you share through WhatsApp (as a document) or save to your phone.

When you select several files you can **send them as one file** (up to 50 MiB together). Their
names, types and bytes are all inside the single encrypted payload, so the outside shows one file
and not how many are in it. The recipient needs Veil 0.3 or later.

## 5. Receiving a file

The receiver's Veil checks everything **before** showing a single pixel, and fails closed:

1. **Is it a Veil file?** It checks the "magic bytes" at the start, not the file name or type,
   because chat apps rename files. It strictly parses the header and rejects anything malformed,
   truncated or oversized.
2. **Is it for me?** It looks for its own identity among the recipients. If missing: *not for you*.
3. **Do I know the sender?** It looks up the sender's ID among your contacts. If unknown, it is
   rejected; you can import that contact and retry, but it is never trusted automatically.
4. **Check the signature** with the sender's stored public key. If it fails: *tampered*.
5. **Unwrap `K`** with your private X25519 key via HPKE.
6. **Decrypt** the file with AES-256-GCM. The tag check covers the payload and the header.
7. **Show it** in a private in-app viewer, with screenshots blocked and nothing written to disk.
   A file with several items shows them one at a time ("1 of 10"); swipe to move between them.
   Saving normal copies (one, or all) is a separate, explicit action with a warning.

The decrypted bytes are exactly the original bytes. Veil never re-compresses photos.

## 6. How keys are protected on the phone

- The private keys are stored as **Google Tink** keysets, encrypted with an AES-256-GCM key
  that lives inside the **Android Keystore** (secure hardware such as the TEE or StrongBox on
  most phones; the app can't export it).
- If you enable fingerprint / screen-lock protection, that Keystore key only works for 30
  seconds after you authenticate. Veil asks for your fingerprint or PIN every time it unlocks.
- When Veil goes to the background it locks (configurable), drops the keys from memory and
  clears any decrypted preview. Screenshots and the recent-apps thumbnail are blocked.
- Android backups are disabled for the app, so keys are never copied to the cloud.
- The flip side: **no backup means no recovery.** If you uninstall, clear app data, lose the
  phone, or remove your screen lock, the keys are gone, along with access to old files.

## 7. What it does and doesn't protect

**Protects against:** someone getting the attachment, a chat backup, a forwarded copy or a cloud
copy without the recipient's phone; tampering in transit; someone pretending to be your contact
(as long as you verified the fingerprint).

**Does not protect against:**
- metadata: WhatsApp still sees who sent what to whom, when, and roughly how big it was;
- the original photo still sitting in your own gallery;
- a recipient who decides to save, forward or photograph what you sent;
- a hacked or rooted phone;
- a recipient's private key being stolen later. There is no forward secrecy: old files sent to
  that person could then be opened.

Veil has not been independently audited.

## 8. Why these choices

- **Standard, well-studied building blocks only** (AES-GCM, X25519/HPKE, Ed25519, SHA-256), all
  via **Google Tink**, a widely used crypto library designed to be hard to misuse. No home-made
  cryptography.
- **Envelope encryption** makes multiple recipients cheap: the file is encrypted once, and only
  the 32-byte key is wrapped per person.
- **HPKE + a separate signature** because HPKE alone hides the data but doesn't prove who sent
  it; the Ed25519 signature adds sender authenticity.
- **Fixed, strictly parsed binary format with a version number**, so the parser has no
  ambiguity and future algorithm changes can be introduced safely.

## 9. Glossary

- **AES-256-GCM:** fast symmetric encryption with a built-in integrity check (tag).
- **X25519:** elliptic-curve key agreement; two parties derive a shared secret from one
  party's private key and the other's public key.
- **HPKE:** a standard recipe (RFC 9180) for encrypting to someone's public key using key
  agreement + a key-derivation function + symmetric encryption.
- **HKDF-SHA256:** turns a shared secret into proper encryption keys.
- **Ed25519:** a fast, modern digital-signature scheme.
- **SHA-256:** a hash function; any change to the input changes the output unpredictably.
- **Fingerprint:** a short hash of a public identity, used by humans to confirm keys match.
- **Android Keystore:** an OS service, usually backed by secure hardware, that holds keys
  apps can use but not extract.
