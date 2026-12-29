# Backchannel message markers (shared with Backchannel Web)

Invisible trailing characters that Backchannel apps (Android and Web) recognize.
Other Signal apps render nothing for them. Receivers strip the marker before display.

| Meaning       | Body ends with   | Receiver does                                   |
|---------------|------------------|-------------------------------------------------|
| Send silently | U+2063 U+2064    | strip it; show the message, no sound/vibration/notification |
| Auto-reply    | U+2063 U+2062    | strip it; never auto-reply to an auto-reply     |
| Group background | U+2063 U+2061 | group only, sender must be a group admin: a photo message becomes the group's wallpaper (unless the member set their own), a text-only one removes it; then delete the message, no notification |
| Chat background sync | U+2063 U+2060 | Note to Self only (your own account): body is `Chat background (Backchannel)`, newline, `bc-bg:group:<base64 group id>` or `bc-bg:aci:<ACI uuid>`, then the marker. One photo = set that chat's own background on this device; no photo = remove it. Apply without re-sending, delete the message; the sender deletes its own copy once sent |
| Side chat     | U+2063 U+2063    | the first message of a side chat (a new group made from one message of another group). Body: `Side chat from <group name>`, newline, `<author>: "<message text, up to ~300 chars>"`, newline, `bc-side:group:<base64 group id>:<sent timestamp ms>:<author ACI uuid, lowercase>`, then the marker. Display it without the `bc-side:` line and the marker; offer "Go to original message": open the group with that id at the message with that sent timestamp from that author. The ACI may be empty (then just open the group). Other Signal apps show the readable quote plus the short `bc-side:` line |

Catch-up (Android, 2026-12-18): on every start, marked chat-background and group-background messages older than 5 minutes that are still in the database (they arrived before the device's version understood them) are applied oldest first, then deleted as usual. Web should do the same.

Double auto-reply guard (Mike can enable auto-reply on Android and Web at once):
before sending, skip if this account already sent a message ending in the
auto-reply marker in that chat within the cooldown, including sync transcripts
from linked devices. First sender wins.

Agreed 2026-11-11 between the Android and Web threads (v14 forum features).

Side chats (Android, 2026-12-29): the group id is the same as `bc-bg:group:` uses (standard base64 with padding of the 32-byte v2 group id; it has no `:`), so the reference splits on `:`. The side chat itself is an ordinary Signal group named `<group name>: <first 4 words>` (or `<group name>: side chat`), capped at Signal's group name limit, with the original group's disappearing timer. The author name in the quote is the author's profile name, never a local nickname or contact name.
