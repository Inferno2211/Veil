# Veil Architecture

This document describes how the code fits together. For the byte formats, see
[WIRE_FORMAT.md](WIRE_FORMAT.md). For the security assumptions, see
[THREAT_MODEL.md](THREAT_MODEL.md).

## Tech stack

| Component | Technology |
|---|---|
| Language | Kotlin, Java 17 target |
| UI | Jetpack Compose, Material 3 |
| Async | Kotlin coroutines, `StateFlow` |
| Cryptography | Google Tink (`tink-android`) |
| Key protection | Android Keystore |
| Unlock | AndroidX Biometric |
| QR | CameraX + ZXing core |
| Build | Gradle (Kotlin DSL), version catalog, R8 for release |

The versions are in `gradle/libs.versions.toml` and `gradle/wrapper/gradle-wrapper.properties`.

## Repository layout

```
app/src/main/java/app/secureshare/
  MainActivity.kt   the only activity; reads inbound intents
  Session.kt        Session (app state, lock) and SecureShareApp (Application)
  crypto/           formats, envelope encryption, identity storage, Keystore
  data/             contacts store, settings
  platform/         content URIs, outbox, share intents, BiometricPrompt, QR, image decode
  ui/               Compose screens, ViewModel, theme, icons
app/src/main/res/   manifest resources: strings, window theme, launcher icon, backup and provider rules
app/src/test/       JVM tests and golden vectors (dummy keys)
app/src/androidTest/  device tests
docs/               design and process documents
```

## Layers

```
MainActivity ──► ui/ (AppRoot, screens, MainViewModel)
                    │
                    ▼
                 Session ──► data/ ──► crypto/
                    │                    ▲
                    └─────► platform/ ───┘
```

Dependencies point down only. [`AGENTS.md`](../AGENTS.md) section 8 gives the rules.

## State owners

| Owner | Lifetime | Holds |
|---|---|---|
| `Session` | Process | Lock state, unlocked `PrivateIdentity`, contacts, settings, outbox, URI reader |
| `MainViewModel` | Activity (survives rotation) | Back stack, `EncryptState`, `DecryptState`, `ImportState`, snackbar, pending exports |
| Composables | Screen | Dialog flags and other temporary UI state |

`SecureShareApp.onCreate` makes the `Session`, removes old outbox files and attaches the lifecycle
observer.

`Session` is shared by all activity instances. A share target can start a new activity in the task of
a different app.

## Lock state

```
NoIdentity ──create──► Unlocked ◄──unlock── Locked
     ▲                    │                    ▲
     │                    └──background lock───┘
     │
     └──reset (user confirms)── KeyInvalidated / Corrupt
```

- `AppRoot` shows a screen for the lock state first. The back stack applies only to `Unlocked`.
- `lockNow()` does nothing when protection is off.
- Each lock increases `lockEpoch`. The ViewModel collects it and clears decrypted data.
- `KeyInvalidated` and `Corrupt` stay until the user confirms a reset.
- A lock also drops pending plaintext exports. A picker that returns after a lock saves nothing.

### Background lock

`ProcessLifecycleOwner` calls `onStop` and `onStart`. The setting `lockTimeoutSec` gives the delay.
The value `0` locks immediately.

A system picker or chooser also stops the app. Before the app opens one, it sets
`Session.externalFlow`. The app then does not lock immediately, and the limit becomes at least 300
seconds.

### Unlock

1. `UnlockScreen` waits until the activity is `RESUMED`.
2. It shows BiometricPrompt, if protection is on and a screen lock exists.
3. `Session.unlock()` unwraps the keysets with the Keystore key.
4. It loads and decrypts the contacts.

The Keystore key stays usable for 30 seconds after authentication. For this reason, the app always
shows the prompt and does not depend on the Keystore to ask.

## Navigation

There is no navigation library. `MainViewModel.backStack` is a list of `Screen` values.
`AppRoot` has one `when` branch for each value. `back()` also clears the state of the screen that the
user leaves.

## Main flows

### Inbound intent

1. A manifest alias receives `SEND`, `SEND_MULTIPLE` or `VIEW`.
2. `MainActivity.extractUris` keeps `content://` URIs and drops the app's own outbox authority.
3. `MainViewModel.handleInbound` reads the first bytes of a single file.
4. Magic bytes `\x89SSENC` open Decrypt. All other input opens Encrypt.

| Alias | Label | Purpose |
|---|---|---|
| `.EncryptShareTarget` | Veil & share | Share from a gallery or file manager |
| `.OpenEncryptedTarget` | Open with Veil | Open a received document |

Both aliases start the same activity. The label does not select the action. The magic bytes do.

### Encrypt

`MainViewModel.runEncrypt` runs on `Dispatchers.IO`. `UriReader.readBounded` reads at most 25 MiB for
each item. Then there are two paths:

| Path | When | Result |
|---|---|---|
| Bundle | Two or more items, "Send as one file" on, 50 MiB or less in total | `Envelope.encryptBundle` makes one v2 container |
| Separate | All other cases | `Envelope.encrypt` makes one v1 container for each item |

`Outbox.write` writes each container as `veil-<16 hex>.ssenc`.

Then the app shares the outbox files through the FileProvider, or saves them through the system file
picker. If one item fails or the user cancels, the app deletes all outputs of that run.

### Decrypt

1. `UriReader.readBounded` reads at most the maximum container size (v2).
2. `Envelope.decrypt` verifies and decrypts (`WIRE_FORMAT.md` section 3.5).
3. `Session.senderDirectory` resolves the sender: self, current contact key, then archived key.
4. `Decrypted.items` has one entry (v1) or more (v2). A bundle shows in a `HorizontalPager`.
5. Each item shows as an image (`SafeImage`), a text preview (`text/*`, up to 256 KiB), or no preview.
   `ItemPreview` decodes only while the item is on screen.
6. The user can save one item to a file, or all items to a folder.

The app holds the whole container and its plaintext in memory. For this reason the manifest sets
`largeHeap`, and the bundle limit is 50 MiB.

If the sender is unknown, `DecryptState.container` keeps the ciphertext. The user imports the contact,
and the app tries again. If the app is locked, `AppRoot` tries again after the unlock.

### Contact import

Sources: QR scan, pasted text, or a `.sscontact` file. All go to
`MainViewModel.beginImport` → `PublicIdentity.importValidated` → `ImportContactScreen`.

The user compares the fingerprint. "They match" saves the contact as verified. "Verify later" saves
it as not verified. A key replacement moves the old key to `previousKeys`.

## Storage

All paths are in the private app storage.

| Path | Content | Protection |
|---|---|---|
| `files/identity/identity.bin` | Three Tink keysets | Keystore AES-256-GCM, one associated-data string each |
| `files/contacts.bin` | Public keys, nicknames, verified flags | AES-256-GCM with the local-data keyset |
| `files/contacts.bin.unreadable-*` | A contacts file that the app could not read, kept after the user starts a new list | Unchanged |
| `files/outbox/*.ssenc` | Encrypted output | Ciphertext; removed after 24 hours at app start |
| `shared_prefs/settings` | Theme, lock timeout, allow-unverified | None; not secret |

The app writes no plaintext to storage. A decrypted copy exists on disk only after the user exports
it to a location that the user selects.

## Android surface

| Item | Value |
|---|---|
| Permissions in the APK | `CAMERA`, `USE_BIOMETRIC`, `USE_FINGERPRINT`, and one AndroidX internal permission |
| Network permissions | None. The manifest removes them. |
| Exported components from this app | `MainActivity` and the two aliases |
| FileProvider | `app.secureshare.outbox`, not exported, `outbox/` only |
| Backup and device transfer | Disabled |
