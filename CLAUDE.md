# Veil Engineering Guide

This file is the start point for each AI agent and contributor that works in this repository.

It is not the only source of truth. It tells you:

- what this repository is,
- which rules block a merge,
- which documents to read before you change code,
- how to verify a change.

## What this repository is

Veil is an offline Android app. It encrypts photos and files on the phone, and the user sends the
encrypted `.ssenc` file through any chat app. There is no server, no account and no network
permission.

| Item | Value |
|---|---|
| Product name | Veil |
| Internal name | SecureShare (`app.secureshare`, `SSENC`, `secureshare-id`) |
| Language / UI | Kotlin, Jetpack Compose, one activity |
| Cryptography | Google Tink only |
| Android | `minSdk` 30, `targetSdk` 37 |
| Modules | One Gradle module, `:app` |
| License | GPL-3.0. The repository is public. |

Do not rename the internal identifiers. Installed apps and old files depend on them.

## Start here

Read these before a change that is not trivial:

1. [`AGENTS.md`](AGENTS.md): the rules that block a merge.
2. [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md): layers, state, data flows, storage.
3. [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md): setup, commands and step-by-step change recipes.
4. The anchor of the package that you change:

| Package | Anchor | Content |
|---|---|---|
| `crypto/` | [anchor](app/src/main/java/app/secureshare/crypto/AGENTS.md) | Formats, envelope, identity storage |
| `data/` | [anchor](app/src/main/java/app/secureshare/data/AGENTS.md) | Contacts and settings |
| `platform/` | [anchor](app/src/main/java/app/secureshare/platform/AGENTS.md) | URIs, outbox, prompt, camera, image decode |
| `ui/` | [anchor](app/src/main/java/app/secureshare/ui/AGENTS.md) | Screens, ViewModel, theme |

`Session.kt` and `MainActivity.kt` are in the root package. `docs/ARCHITECTURE.md` describes them.

Reference documents:

| Document | Read it when |
|---|---|
| [`docs/WIRE_FORMAT.md`](docs/WIRE_FORMAT.md) | You touch bytes: identity, container, local files |
| [`docs/THREAT_MODEL.md`](docs/THREAT_MODEL.md) | You touch a security behaviour |
| [`docs/HOW_IT_WORKS.md`](docs/HOW_IT_WORKS.md) | You need the plain-language design |
| [`docs/TESTING.md`](docs/TESTING.md) | You plan verification |
| [`docs/DEVIATIONS.md`](docs/DEVIATIONS.md) | You wonder why a usual library is absent |
| [`docs/RELEASE.md`](docs/RELEASE.md) | You prepare a release |
| [`docs/ROADMAP.md`](docs/ROADMAP.md) | You plan a new feature |

## Repo contract

These rules are mandatory:

- Commit or push only when the owner asks. If you are on `main`, make a branch first.
- Keep the app offline. Do not add a network permission or a network library.
- Do not write custom cryptography. Use Tink.
- Do not change a v1 or v2 byte format. Add a new version.
- Do not log file names, URIs, keys or plaintext.
- Do not replace or delete an identity unless the user confirms it.
- Do not commit keystores, `keystore.properties`, `local.properties`, real keys or real photos.
- Do not weaken the app lock, `FLAG_SECURE`, input limits or fingerprint verification to make a
  feature work.

## Working model

1. Read the code before you propose a change. Do not rely on memory or on this guide alone.
2. Identify the layer, the stored data, the tests and the security effect.
3. Make the smallest safe change that agrees with the current patterns.
4. Run the checks in "Verification defaults".
5. Review the change against `AGENTS.md`.
6. Update the related documents in the same change.

Use `/code-review` for each code change. Use `/security-review` for changes to cryptography, input
parsing, storage, intents, the manifest or the lock.

## Risk tiers

| Tier | Examples | How to work |
|---|---|---|
| Low | Documents, UI text, colours, layout, new tests | Implement and verify |
| Medium | New screen, new setting, new picker, ViewModel logic | Implement, test on a device or emulator |
| High | Anything in `crypto/`, stored formats, `Session` lock logic, manifest, inbound intents, FileProvider paths, dependencies, signing | Plan first. A person must review before merge. |

## Settled decisions

Do not change these without a request from the owner. Do not report them as review findings.

- No Room, DataStore, Navigation Compose, ML Kit or material-icons. See `docs/DEVIATIONS.md`.
- Private keys are Tink software keysets that a Keystore key wraps. They are not hardware keys.
- There is no backup and no recovery.
- There is no forward secrecy and no revocation.
- Outbox files stay for 24 hours after a share, because the receiving app reads them late.
- No WhatsApp-specific share shortcut. The app uses the Android chooser.
- No dependency injection framework. `Session` is the composition root.

## Verification defaults

Run the smallest set that covers the change. On Windows, use `gradlew.bat` in place of `./gradlew`.

| Change | Checks |
|---|---|
| Documents only | Read the text again. Make sure that links and names are correct. |
| Kotlin | `./gradlew testDebugUnitTest lintDebug` |
| Build, manifest, dependencies | Also `./gradlew assembleDebug`, then check the APK permissions |
| Keystore, FileProvider, image decode | Also `./gradlew connectedDebugAndroidTest` |
| UI, intents, lock, camera | Also a manual test on a device. Say what you tested. |
| ProGuard rules or dependencies | Also a release build on a device. R8 can break Tink at run time. |

If you cannot run a check, say so. Do not report it as passed.

## Writing style

Write documents and explanations in plain, short sentences (ADS-STE100 Simplified Technical
English): one idea in each sentence, active voice, the same word for the same thing.
