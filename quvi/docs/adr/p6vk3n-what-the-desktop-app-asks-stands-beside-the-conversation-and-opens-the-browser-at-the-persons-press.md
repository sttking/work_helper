# p6vk3n. What the desktop app asks stands beside the conversation, and the browser opens at the person's press — Decision Record

> Date: 2026-12-28
> Decision: an ask of the app that comes up by itself — a command's approval, a step-up, a server's first key — is a panel in the main window's upper right that takes neither the keyboard nor the presses outside it. The issuer's page opens when the person presses the panel's button, and the nonce is asked for then.
> Rejected: a dialog over the screen — nothing else could be done until it was answered; a second factor asked less often — a matter of its own; one list of all asks — an approval is read one at a time.
> 영향 도메인: app_shell, remote_dirs, pc_files

## 1. Context

Every page of the app was a dialog over the whole main window, and kept the keyboard. An ask comes from an agent's work, not from
what the person is doing: one that came up while they dictated left the recording running with no way to end it, and Esc, which ends
a voice conversation, closed the dialog and so refused the connection. The step-up opened the browser at once and took the keyboard
a second time.

The dialog added nothing to the step-up's safety. The proof is the issuer's page and the PC's PIN or biometric; the app's page only
says what is waited for.

## 2. Decision

1. An ask that comes up by itself and is answered with a press is a panel: approvals, the network through the PC, the step-up and
   the issuer's login, a server's first host key, an agent's delivery, opening a PC folder and reading a marked file.
2. It takes no keyboard. Esc closes it only while the keyboard is on it. F6 goes there and back.
3. A press counts only when it began after the panel had stood still for half a second, and pressing on starts the time again.
4. One place: the oldest is shown and says how many wait behind it. Each is answered on its own. A step-up whose page is open in the
   browser goes behind those that can be answered in the app.
5. The issuer's page opens at the person's press, and the nonce is asked for then: the issuer ends it five minutes after giving it.
6. With the main window minimised or hidden the panel is a small window in the corner of the screen, above the others and not made
   active. With the main window behind another program's, the taskbar and a notification say that something waits.
7. A value typed in — a secret slot's, a sealed one, a sign-in's prompt — keeps the dialog. Over a live conversation, a secret typed
   or pasted while the keyboard is still in the composer would be sent to the conversation. What the person opened keeps it too.

## 3. Why

VS Code keeps a modal dialog for what cannot go on without an answer and shows the rest in a corner
([notifications](https://code.visualstudio.com/api/ux-guidelines/notifications)). Chromium's permission prompts drop what is pressed
in their first 500 ms ([security considerations for browser UI](https://chromium.googlesource.com/chromium/src/+/main/docs/security/security-considerations-for-browser-ui.md)); the half second is theirs. 1Password's users report both failures this has to avoid: a prompt that
takes the focus away, and one that comes up where nobody sees it.

What the dimmed screen gave — that the page under it could not be mistaken for the app — is given by the title bar, which no page
can draw on and which says that an ask waits.

## 4. Consequences

- **`app_shell.md`** — SHL-C26 is the rule.
- **`remote_dirs.md`** — RD-I27: the nonce and the page follow the person's press.
- **`pc_files.md`** — PCF-I20: the system's folder dialog opens at the person's press.
- A connection waits for its step-up before it reaches the host, so a late press does not meet the host's sign-in time limit.

## 5. Intended asymmetries / exceptions

- The dialogs of decision 7 still hold up a recording while they are up.
- A changed host key keeps its dialog: it compares two fingerprints and is rare.
- On a window narrower than the conversation and the panel together, the panel covers the upper right of the earlier messages; the
  composer and the newest words stay clear.
