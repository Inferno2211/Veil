# Veil Roadmap

These are ideas, not promises. Nothing in this document is implemented. The effort values are rough
estimates. Each feature must keep the app offline.

## Sender controls: view once and no saving

| Control | What Veil does |
|---|---|
| No saving | Veil shows the file, but hides "Save decrypted copy" and "Save all". |
| View once | Veil opens the file one time. Then Veil refuses to open it again. |

### Limits

These controls are deterrents. They are not security guarantees, because the recipient has the key.

- The recipient can photograph the screen with a different device.
- A recipient who uses a modified build from the start can ignore the controls. The source code is
  public.
- A rooted phone can read the content or undo the "opened" record.
- The `.ssenc` file stays in the chat. Veil refuses it, but Veil cannot delete it.

The UI and the documents must say this. Do not use words such as "cannot be saved".

### Design notes

- The sender's choice must be inside the encrypted and signed content, so that nobody can remove it.
- This needs a new format version. Older apps must reject such a file, not ignore the control.
- View once needs a local record of opened container IDs. Encrypt it with the local-data keyset and
  write it atomically.
- A reinstall or "Clear data" deletes the keys also. Thus it cannot reset the record and reopen a
  file.
- Decide when a file counts as opened. Consider a crash, an app lock and a phone call during the
  view.
- Decide how "include myself" works with view once.
- Update `THREAT_MODEL.md`. It says that a recipient can keep what you send, and this stays true.

Effort: medium. Risk tier: high.

## Done in 0.4.0

Encrypted text notes, photos taken inside Veil (memory only), and a full-screen viewer with pinch and
double-tap zoom.

## Small features

| Feature | Value | Effort |
|---|---|---|
| Remember last recipients | Fewer taps. Store it with the encrypted contacts. | Small |
| Remove photo location data | Optional. The file is then not an exact copy. | Small to medium |

## Large features

| Feature | Value | Concern |
|---|---|---|
| Key backup and restore | A lost phone does not lose all access | Needs a strong passphrase design. Changes the settled "no recovery" decision. |
| Large files and long video | Removes the 25 MiB and 50 MiB limits | Needs encryption in parts and a new format |
| Video and audio playback | No unencrypted copy is necessary | Most useful after large files |
| PDF preview | No unencrypted copy is necessary | Untrusted PDF input needs care |

## Not planned

Cloud sync, accounts and in-app chat. They break the offline promise.
