# crypto — package anchor

> Keep this short: boundaries, entry points, invariants, links.
> Bytes: [`docs/WIRE_FORMAT.md`](../../../../../../../docs/WIRE_FORMAT.md). Risk tier: **high**.

## What this package owns

Algorithms, binary formats, envelope encryption and protected identity storage.
It does **not** own contacts (`data/`), file input and output of user content (`platform/`) or the
lock state (`Session`).

## Entry points

- `Suite1`: algorithm parameters, lengths, Tink registration
- `PublicIdentity`: 70-byte public identity, text form, fingerprint; `importValidated` for input
- `PrivateIdentity`: the three unlocked keysets
- `Envelope.encrypt` / `Envelope.decrypt`; `SenderDirectory`; `DecryptError`
- `ContainerCodec.kt`: `Limits`, `ContainerHeader`, `ParsedContainer`, `InnerPayload`, `BundlePayload`
- `IdentityStore`: `identity.bin`; `WrappingKeys` is the test seam; `atomicWrite` is also here
- `KeystoreAead`: the only Android code in this package
- `Bytes.kt`: `ByteReader`, `ByteWriter`, `FormatException`

## Invariants

- v1 (one file) and v2 (bundle) are frozen. This includes the `SecureShare/v1/...` and
  `secureshare/.../v1` strings, which v2 also uses.
- A single file is always v1, so that older apps can open it.
- Each container has a new random data key.
- The header is the GCM associated data. The signature covers the header and the payload digest.
- Decrypt order: parse, recipient, sender, signature, unwrap, decrypt, inner parse.
- Parse with `ByteReader`. Check limits before allocation. Call `expectEnd()`.
- Call `Suite1.register()` before you use or parse keys.
- `PublicIdentity.decode` checks structure only. Use `importValidated` for untrusted text.
- `FormatException` messages must not contain user data.

## Decisions

| When | Do | Not |
|---|---|---|
| You need a new layout | New version or suite, new golden directory | Edit v1 or v2 |
| A Keystore error occurs | Throw `NeedsAuthException` or `KeyInvalidatedException` | Regenerate the identity |
| You test storage on the JVM | `FakeWrappingKeys` | Mock Tink |

## Verify

`./gradlew testDebugUnitTest` · device: `./gradlew connectedDebugAndroidTest`
