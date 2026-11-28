# ui — package anchor

> Keep this short: boundaries, entry points, invariants, links.
> Recipes: [`docs/DEVELOPMENT.md`](../../../../../../../docs/DEVELOPMENT.md).

## What this package owns

Compose screens, navigation, the ViewModel and the theme.
It does **not** own cryptography, file formats or lock rules.

## Entry points

- `AppRoot.kt`: lock-state switch, screen `when`, all activity-result launchers, `Actions`
- `MainViewModel.kt`: `Screen`, back stack, encrypt, decrypt and import logic
- `ScreensMain.kt`: onboarding, unlock, recovery, home, settings, about
- `ScreensCrypto.kt`: encrypt and decrypt
- `ScreensContacts.kt`: contacts, import, QR scan, my identity
- `Components.kt`: `ScreenScaffold`, `InfoCard`, `ActionCard`, `ConfirmDialog`, `FingerprintGrid`
- `Theme.kt`: OLED dark and light colour schemes · `Icons.kt`: `VeilIcons`

## Invariants

- Screens receive `Actions`. Activity work (pickers, prompts, chooser) goes through it.
- Reuse the shared components. Use `MaterialTheme` colours, not new colour literals.
- Add an icon as a path in `VeilIcons`. Do not add the material-icons library.
- Clear plaintext state when the user leaves the screen and when the app locks.
- Make the whole row toggle a switch or checkbox, not only the control.
- Destructive actions need a `ConfirmDialog`. Identity deletion needs two.
- Do not disable the Unlock button. A lost prompt must not block the user.

## Known traps

- The app name in the UI is "Veil". Code names still use `SecureShare` (`SecureShareTheme`).
- `vm.pendingExport` also carries ciphertext and public data. `onLocked()` drops it only when
  `plaintext` is true. Pass `plaintext = true` for decrypted content.
- Zoom gestures consume drags only when zoomed or with two fingers. Otherwise the bundle pager cannot
  swipe.
- `import.replaceTarget` must survive `import.clear()` during a key replacement. `back()`,
  `beginImport` and `ScanQrScreen` keep it deliberately.

## Verify

`./gradlew testDebugUnitTest lintDebug`. There are no UI tests. Test on a device in dark and light
theme, and include a lock and unlock during the flow.
