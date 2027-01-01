# s5q8nm. A successful sign-in takes the slot back from its long-lived token — Decision Record

> Date: 2026-10-29
> Affects: `../spec/claude_agent_harness.md` (I18) · `server/src/common/ClaudeLoginService.ts` · `server/src/modules/claude/ClaudeCredentials.ts`
> Relation: partly supersedes [t8yk3w](./t8yk3w-a-slot-can-run-on-a-long-lived-token-issued-on-the-claude-page.md) §4 (the last consequence: signing in again does not displace a token). Issue #1431.

## 0. Summary / TL;DR

The CLI takes a slot's long-lived token over its login file, so a token that stays after someone signs the slot in again
keeps winning: the new login is never used. A sign-in that succeeds on the account management page now removes the
slot's `.long-lived-token.json`, and the slot runs on its login again. Issuing a token puts the slot on the token, as
before. So the two are symmetrical: whichever was done last is what the slot runs on.

## 1. Context

- `claude-p` and the session daemon put the token into `CLAUDE_CODE_OAUTH_TOKEN` whenever the file is readable, and the CLI
  takes that over the login file of the same directory (t8yk3w (3)).
- t8yk3w left the way back to the login to a person on the box: "the file is removed on the box by hand". The app has no way
  to remove a token.
- A slot whose token is refused therefore cannot be recovered from the page. A re-login is the one action the page offers for
  a slot that does not work, and it does nothing while the file is there (#1431: a conversation on such a slot answers
  401 after the slot was signed in again).

## 2. Decision

| Decision | Value | Basis |
|---|---|---|
| (1) When the token is removed | When a sign-in (`claude auth login`, not `setup-token`) of the slot finished with exit 0 and `claude auth status` then reports a login | The sign-in is the person saying "run this slot on its login". The status check is the one the flow already makes before it lifts the slot's expired-authentication mark |
| (2) What is removed | Only `<slot dir>/.long-lived-token.json`; the login file is not touched | The app only reads the login file and never writes it (`../spec/fleet_watch.md` I19: the CLI rewrites it when it refreshes, and a second writer could leave it half-written). Those rules are written for the usage poll; this decision reads them as covering the sign-in too |
| (3) A removal that fails | Does not fail the sign-in. A warning is logged and the slot keeps running on the token until the file is removed | The sign-in itself did succeed |
| (4) Issuing a token | Unchanged: the issue flow writes the token, which the CLI then takes over the login file, and the login file is left alone | The opposite request, and the same rule read the other way: the last of the two is what the slot runs on. The login file stays for two reasons: the app does not write it (the rules above, read the same way), and it is what the slot returns to when the token goes — if it is still within its 28 days |

## 3. Alternatives

- **A button on the slot card that removes the token.** An explicit way back, but one more action to know about, and the
  re-login that people already press would still do nothing.
- **Both.** Left until the sign-in alone proves not to be enough.
- **Removing a token the usage poll found refused.** Needs a refusal to be told from a token that is only briefly wrong,
  and deletes a credential on a reading, not on a person's request.

## 4. Consequences

- A person who signs a slot in again gets the login back without anyone on the box. Whoever wants the token back issues it
  again.
- A sign-in that the person starts while the token is healthy also removes it. The token is gone for good: the page has no
  undo, as before.
- Nothing is changed for a slot that has no token.
