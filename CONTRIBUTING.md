# Contributing

Thanks for helping! Start with [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) (setup and change recipes) and
[AGENTS.md](AGENTS.md) (the review rules). A few ground rules keep Veil small and safe:

- **Keep it offline.** No INTERNET permission, analytics, crash reporters, ads or network libraries.
- **Keep dependencies minimal.** Explain any new dependency in the PR.
- **No custom cryptography.** Use Google Tink primitives. Any change to the algorithms or file format
  needs a new `version`/`suite` value in `docs/WIRE_FORMAT.md`, new golden vectors, and must still open
  existing v1 files.
- **Never log** file names, URIs, keys or plaintext.
- **Tests:** run `./gradlew testDebugUnitTest lintDebug` before opening a PR. If you touch Android
  integration, also run `connectedDebugAndroidTest` and describe what you tested on a real device.
- Never commit signing keys, `local.properties`, or real photos/keys. Test fixtures must use dummy keys.

Security issues: see [SECURITY.md](SECURITY.md). Please don't file them publicly.

By contributing you agree your contribution is licensed under GPL-3.0.
