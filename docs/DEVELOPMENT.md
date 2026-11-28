# Veil Development Guide

This document gives the setup, the commands, the code conventions and the procedures for usual
changes. The merge rules are in [`AGENTS.md`](../AGENTS.md). The design is in
[ARCHITECTURE.md](ARCHITECTURE.md).

## Setup

You need:

- JDK 17 or later.
- Android SDK with `platforms;android-37.2` and `build-tools;36.0.0`.
- `local.properties` with `sdk.dir=…`. Android Studio makes this file.

## Commands

On Windows, use `gradlew.bat`. In PowerShell, write `.\gradlew`.

| Task | Command |
|---|---|
| Debug APK | `./gradlew assembleDebug` |
| JVM tests | `./gradlew testDebugUnitTest` |
| One test class | `./gradlew testDebugUnitTest --tests '*EnvelopeTest*'` |
| Lint | `./gradlew lintDebug` |
| Device tests | `./gradlew connectedDebugAndroidTest` |
| Release APK | `./gradlew assembleRelease` (see [RELEASE.md](RELEASE.md)) |
| Install | `adb install -r app/build/outputs/apk/debug/app-debug.apk` |
| APK permissions | `$ANDROID_HOME/build-tools/36.0.0/aapt2 dump permissions <apk>` |

There is no CI. Builds and tests run on your machine only. Run `testDebugUnitTest lintDebug` before
each push. Do not run `connectedDebugAndroidTest` on a phone that has real data, because it can
uninstall the app.

Do not uninstall the app from a phone that has real data. An uninstall deletes the keys. A debug
build and a release build have different signatures, so one cannot replace the other.

## How to make a change

1. Make a branch.
2. Read the anchor of each package that you change.
3. Make the change. Add or update tests.
4. Run the checks in [`CLAUDE.md`](../CLAUDE.md), "Verification defaults".
5. Update the documents that the change makes wrong.
6. Open a pull request. Say what you tested, and on which device.

## Code conventions

- Follow the style of the file that you edit. The code is compact: short functions can be one line.
- Comments tell why, not what. Keep the existing comments that give a security reason.
- Use sealed types for states and errors (`LockState`, `DecryptError`, `ReadError`, `Screen`).
- Return a result type to the UI (`UnlockResult`). Do not show raw exception messages from platform
  or library code.
- Run I/O on `Dispatchers.IO` and cryptography on `Dispatchers.Default` or `Dispatchers.IO`.
- Rethrow `CancellationException`.
- Fill temporary key and plaintext arrays with zero when you are done. This is best effort only.
- Add a limit before each allocation that uses input data.
- Use `Log` rarely. R8 removes `Log.v`, `Log.d` and `Log.i` from release builds, but not `Log.w` or
  `Log.e`.

## Tests

| File | Runs on | Covers |
|---|---|---|
| `EnvelopeTest` | JVM | Envelope, container parser, identity text, fuzz |
| `StorageTest` | JVM | Identity store with `FakeWrappingKeys`, contacts, file names |
| `GoldenVectorTest` | JVM | A fixed v1 container still opens |
| `HostEncryptTool` | JVM | Not a test. A tool that encrypts a file for a device. |
| `DeviceCryptoTest` | Device | Real Keystore, FileProvider, image limits |

Notes:

- One generator test and the host tool show as "skipped". This is correct.
- The JVM tests share one process. A missing `Suite1.register()` call can pass here and fail on a
  device. Call it before you parse or use keys.
- The golden tests fail if a fixture is missing. Do not delete, move or regenerate the fixtures.

The golden generator only creates a fixture that does not exist. It never rewrites an existing one.

### Test decryption on a device

```sh
SS_TOOL_RECIPIENT=<device .sscontact> SS_TOOL_IN=<file> SS_TOOL_OUT=<out.ssenc> \
  ./gradlew testDebugUnitTest --tests '*HostEncryptTool*' --rerun
```

Optional: `SS_TOOL_MIME` (default `image/png`) and `SS_TOOL_TAMPER=1`. Then import the dummy "alice"
identity from `app/src/test/resources/golden/v1/README.txt` on the device and open the output. Delete
that contact after the test.

## Recipes

### Add a screen

1. Add a value to `sealed interface Screen` in `ui/MainViewModel.kt`.
2. Add a branch to the `when` in `ui/AppRoot.kt`.
3. Write `fun XScreen(a: Actions)` in the related `ui/Screens*.kt` file. Use `ScreenScaffold`.
4. Open it with `a.vm.navigate(Screen.X)`.
5. If the screen has state, clear it in `MainViewModel.back()`. If the state holds plaintext, clear it
   in `onLocked()` also.

### Add a setting

Settings must not be secret.

1. Add a field with a safe default to `SettingsState` in `data/Settings.kt`.
2. Read it in `read()` and write it in `update()`. Limit the range of numbers.
3. Add the control to `SettingsScreen`. Use `SwitchRow` or `RadioRow`.
4. Update the SharedPreferences row in `docs/DEVIATIONS.md`.

### Add a system picker or other external activity

1. Register the launcher in `AppRoot`.
2. Pass it to `Actions`, and add a method that calls `external()` and then `launch`.
3. Call `ready()` first in the result callback, also when the result is empty.

If you omit step 2, the app can lock while the picker is open, and the user loses the flow.

If the result writes plaintext, hold the data in the ViewModel and drop it in `onLocked()`.

### Add a field to a contact

1. Add the field to `Contact` with a default.
2. Increase `ContactCodec.VERSION`.
3. Make `decode` read version 1 and the new version.
4. Add tests: new round trip, old bytes still decode, bad input fails.

**Warning:** If `decode` rejects the old version, the app reports that contacts cannot be read. It
keeps the file, but the user sees no contacts.

### Add a format version

1. Get approval from the owner.
2. Write the new layout in `docs/WIRE_FORMAT.md`.
3. Add a new `version` or `suite` value. Keep the older parsers and decryption paths.
4. Point the golden generator to a new directory, for example `golden/v3/`. Run it with
   `SECURESHARE_GEN_GOLDEN=1`.
5. Add a test that opens the new fixtures. Keep the older tests.
6. Update `docs/THREAT_MODEL.md` and `docs/HOW_IT_WORKS.md`.

The same rules apply to `identity.bin`. If the app cannot read an old identity file, it shows
"Identity unavailable", and the user can only delete the identity.

### Accept a new inbound type

1. Add the `<data>` line to the correct alias in `AndroidManifest.xml`.
2. Keep the dispatch by magic bytes. Keep the `content` scheme filter.
3. Test from a real source app.

### Add or update a dependency

1. Change `gradle/libs.versions.toml`, then `app/build.gradle.kts`.
2. Run the tests, lint and a debug build.
3. Check the APK permissions. A library can add one.
4. Install a release build on a device. Create an identity, restart the app, unlock, encrypt and
   decrypt.

Keep the `fragment` version pin. Without it, `biometric` brings an old version, and activity results
crash.

### Change UI text about security

The same claims are in more than one place: `THREAT_MODEL_SHORT` and `AboutScreen`
(`ui/ScreensMain.kt`), `README.md`, `docs/HOW_IT_WORKS.md` and `docs/THREAT_MODEL.md`. Keep them in
agreement.

### Rename or rebrand

Change only display text (`res/values/strings.xml`, UI strings, documents). Do not change
`applicationId`, magic bytes, the `secureshare-id:` prefix, domain-separation strings,
associated-data strings, the Keystore alias prefix or the provider authority.

The outbox authority is in two places: `AndroidManifest.xml` and `Outbox.AUTHORITY`.

## Troubleshooting

| Symptom | Usual cause |
|---|---|
| SDK package not found | `platforms;android-37.2` is not installed, or `local.properties` is wrong |
| "Identity unavailable" after a code change | The identity format or Tink registration changed |
| Works in debug, fails in release | R8 removed or changed a class; check `app/proguard-rules.pro` |
| App locks when a picker returns | `externalFlow` is not set for that picker |
| Biometric prompt does not appear | The activity was not resumed when the code called the prompt |
| Update does not install | Different signing key, or `versionCode` did not increase |
