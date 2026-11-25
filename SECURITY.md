# Security policy

Veil is a cryptography app, so security reports are very welcome.

## Reporting a vulnerability

**Please do not open a public issue.** Use GitHub's private reporting instead:
**Security** tab → **Report a vulnerability**. Include the affected version, steps or a proof of
concept, and the impact you expect. You will get a reply as soon as possible, and credit in the
release notes if you want it.

In scope: anything that breaks the guarantees in [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md), such as
decrypting without the recipient key, forging a sender, undetected tampering, key or plaintext leaks
(storage, logs, backups, other apps), parser crashes on hostile files, or app-lock bypasses.

Out of scope: the limitations already listed in the threat model (metadata, rooted devices,
no forward secrecy, a recipient copying what they received).

## Supported versions

Only the latest release gets fixes.

## Audit status

Veil has **not** been independently audited. It relies on Google Tink for all cryptographic
primitives and uses no custom cryptography.
