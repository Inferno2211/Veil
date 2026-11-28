# data — package anchor

> Keep this short: boundaries, entry points, invariants, links.
> Storage map: [`docs/ARCHITECTURE.md`](../../../../../../../docs/ARCHITECTURE.md).

## What this package owns

The contact list on disk and the non-secret preferences.
It does **not** own the identity (`crypto/IdentityStore`) or the in-memory contact state (`Session`).

## Entry points

- `Contact`: nickname, public identity, verified flag, `previousKeys`
- `ContactCodec`: pure binary codec
- `ContactStore`: `contacts.bin`, encrypted with the local-data keyset, atomic writes
- `SettingsRepository` / `SettingsState`: `SharedPreferences` with a `StateFlow`

## Invariants

- `contacts.bin` is encrypted and authenticated, so that nobody can edit a verified flag.
- Writes go through `Session.saveContacts` or `Session.updateContact`.
- If a load fails, `ContactStore.unreadable` is true and `save` throws. Only `setAside()`, after a
  user confirmation, renames the file.
- Settings hold no secrets, file names, URIs or history.
- The codec stays free of Android imports.

## Known traps

- A change to the layout without support for the old version hides all contacts behind the
  "could not be read" warning.
- The nickname limit is `Contact.MAX_NICKNAME_CHARS`, but `ui/ScreensContacts.kt` also uses the
  number `40` directly.
- `ThemeMode` is stored by ordinal. Add new values at the end only.

## Verify

`./gradlew testDebugUnitTest --tests '*StorageTest*'`
