# Review Contract

This document gives the mandatory rules for each change. AI agents and reviewers must use it as a
merge-blocking contract. If a **REJECT** condition is true, reject the change.

For routing, see [`CLAUDE.md`](CLAUDE.md). For patterns and commands, see
[`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md).

## 1. Offline and dependencies

The app must not use the network. The manifest removes network permissions that a library can add.

Keep dependencies few. Declare each version in `gradle/libs.versions.toml`. Give the reason for each
new dependency.

**REJECT if:**

- The merged manifest has `INTERNET` or a different network permission.
- A `tools:node="remove"` line is gone from the manifest.
- The change adds analytics, crash reports, ads, Firebase, Play Services or a network library.
- A new dependency has no reason.

## 2. Cryptography and formats

Use Tink primitives only. `docs/WIRE_FORMAT.md` defines the bytes, and v1 and v2 are frozen.

A change to an algorithm or a layout needs a new `version` or `suite` value, new golden vectors, and
the app must continue to open all older files.

Parsers must be strict: exact lengths, bounded counts, no trailing bytes, strict UTF-8.

**REJECT if:**

- The change implements a primitive, mode or key derivation by hand.
- A v1 or v2 byte layout, domain-separation string or associated-data string changes.
- An existing golden fixture in `app/src/test/resources/golden/` changes.
- A parser accepts unknown versions, non-zero reserved bits or extra bytes.
- Code allocates memory from an untrusted length before it checks a limit.
- `java.util.Random` or `kotlin.random.Random` makes a key, ID or nonce.

## 3. Authentication before display

Decryption must fail closed. Follow the order in `docs/WIRE_FORMAT.md` section 3.5. Do not show,
cache or write plaintext before all checks pass.

**REJECT if:**

- Code uses plaintext before the signature check and the GCM tag check pass.
- An unknown sender becomes trusted without a user action.
- A changed contact key replaces the old key without a warning, or keeps `verified = true` without a
  new user confirmation.
- The app sends to an unverified contact while "Allow sending to unverified contacts" is off.

## 4. Plaintext and secrets

Plaintext stays in memory. The only way out is an explicit export that shows a warning.

**REJECT if:**

- Plaintext goes to app storage, `cache/`, an image-loader cache, saved instance state or the
  clipboard.
- A private key leaves the device or goes to a log, an intent or a UI string.
- A log or exception message contains a file name, URI, nickname, key or content.
- A new setting in `SharedPreferences` holds a secret, a file name, a URI or a history.
- Android backup or device transfer becomes enabled.

## 5. Identity and local data

The app never makes a replacement identity without a request. Writes to `identity.bin` and
`contacts.bin` must use `atomicWrite`.

**REJECT if:**

- A failed load deletes or regenerates the identity.
- A format change to `identity.bin` or `contacts.bin` cannot read the old format.
- A write to these files is not atomic.
- `Session.resetIdentity()` runs without a user confirmation.

## 6. App lock

When the app locks, it must drop the private keys and the decrypted previews.

**REJECT if:**

- New state holds plaintext and `MainViewModel.onLocked()` or the `lockEpoch` signal does not clear
  it.
- An unlock path skips BiometricPrompt while protection is on and a screen lock exists.
- A new system picker or chooser does not set `externalFlow`, or does not reset it.
- `externalFlow` stays `true` without a time limit.
- `FLAG_SECURE` or the recents-screenshot block is removed.

## 7. Untrusted input and exported surface

Treat each inbound intent, URI, file, name, MIME type and QR text as hostile.

**REJECT if:**

- The app accepts a URI scheme other than `content`.
- The app reads its own outbox authority as input.
- A read has no size limit. Use `UriReader.readBounded`.
- The app selects an action from a file extension or a declared MIME type. Use magic bytes.
- A sender-supplied name becomes a path, or skips `FileNames.sanitize`.
- An image decode skips `SafeImage`.
- A new component is exported without a stated need.
- The FileProvider exposes a directory other than `outbox/`.

## 8. Code structure

| Layer | May use | Must not use |
|---|---|---|
| `crypto/` | JVM, Tink | `ui/`, `data/`, `platform/` |
| `data/` | `crypto/` | `ui/` |
| `platform/` | `crypto/` | `ui/` |
| `Session` | `crypto/`, `data/`, `platform/` | `ui/` |
| `ui/` | All of the above | Direct Tink calls, direct private file access |

Keep Android imports out of `crypto/`, except `KeystoreAead.kt`. This lets JVM tests run the code.

**REJECT if:**

- A layer imports a layer that the table forbids.
- Cryptography or file-format logic is in a composable or in the ViewModel.
- Blocking I/O or cryptography runs on the main thread in new code.

## 9. Tests

**REJECT if:**

- New logic in `crypto/` or `data/` has no JVM test.
- A new parser has no test for malformed and truncated input.
- A bug fix in tested code has no test that fails without the fix.
- A test needs the network or a real key.
- A test is disabled or weakened to make the build pass.

## 10. Documents

**REJECT if the change makes one of these wrong and does not correct it:**

- `docs/WIRE_FORMAT.md`: formats.
- `docs/THREAT_MODEL.md`: security claims.
- `docs/DEVIATIONS.md`: design choices.
- `docs/HOW_IT_WORKS.md` and `README.md`: user-visible behaviour and limits.
- In-app text: `THREAT_MODEL_SHORT` and `AboutScreen` in `ui/ScreensMain.kt`.
- The package anchor (`AGENTS.md` in the package directory).

Do not claim that the app is audited. It is not.
