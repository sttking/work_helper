# wq5t8h. A slot's long-lived token is its default credential — tried before it is kept, and taken off when it is refused — Decision Record

> Date: 2026-12-02
> Affects: `../spec/claude_agent_harness.md` (I18, I21) · `../spec/fleet_watch.md` (C8) · `server/src/common/ClaudeLoginService.ts` · `server/src/modules/claude/ClaudeSlotService.ts` · `server/src/modules/claude/ClaudeUsageClient.ts` · `server/src/modules/orchestrator/ClaudeSlotAutoMoveService.ts` · `server/src/common/ErrorNotificationService.ts` · `web/src/islands/claude-auth.tsx` · ADR [t8yk3w](t8yk3w-a-slot-can-run-on-a-long-lived-token-issued-on-the-claude-page.md), [s5q8nm](s5q8nm-a-sign-in-takes-the-slot-back-from-its-long-lived-token.md), [5kd7vh](5kd7vh-sessions-move-off-a-nearly-full-claude-account-on-their-own-in-three-steps.md)

## 0. Summary / TL;DR

A slot runs on a long-lived token by default. The Claude 사용량 page offers it as the first action and the 28-day sign-in
as the way back. A token is kept only after one call with it succeeds. A token Anthropic refuses later is taken off its
slot by the app, and the CTO is told. The refusal is seen when a turn fails to authenticate, or when the usage poll is
refused two polls in a row. The slot then runs on its sign-in if one is left, and leaves assignment if not. No standby
sign-in is kept. The automatic move's "nowhere to go" notice names the accounts whose usage cannot be read.

Decided 2026-12-02, in conversation ("longlived token이 가능하면 그걸 기본값으로 두고, 그걸 실패할 때만 28일 토큰으로";
no standby sign-in; two refused polls).

## 1. Context

- **2026-12-02, an account went unseen.** philoyyj reached 98% and then 99% of its 7-day window. The automatic move
  found nowhere to go, although business had just reset (1%, the next reset 12-08). business had no usage reading at
  all: no history bucket for 14 days. It was idle and ran on its login file, so its access token had expired. The usage
  poll only reads, and cannot refresh a token. Its 28-day login was still alive. The sessions moved only after an admin
  moved one onto business by hand: that call refreshed the token, and the next poll read business.
- **No slot held a long-lived token.** t8yk3w made one possible. It is valid for a year whatever the slot's use, so an
  idle slot's usage stays readable. It was tried once, on kjw on 10/28–29 (four issues, two with a code). The token was
  refused with `401 OAuth access token is invalid`. The CLI takes the token over the login file, so kjw went down until
  the file was removed by hand (#1431). The cause was left open, and nobody issued a token again.
- **The cause, found 2026-12-02.**
  - The removed file was 178 bytes. With the stored layout, that is a 113-character token; a whole token is 108.
  - The CLI (2.1.284) draws the gap between words as a cursor move (`ESC[nG`), and the issuing code removed terminal
    control with nothing in its place. The token's 108 characters were therefore read together with the word after
    them, "Store" ("Store this token securely"), and the 113 characters were saved.
  - The capture accepted any run of 80 or more such characters. The token was saved without a call, and "✅ 장기 토큰
    등록" said it worked.
  - The same removal also hid the CLI's own errors: `OAuth error` read as "OAutherror", which nothing matched.

## 2. Decision

| # | Decision | Value | Basis |
|---|---|---|---|
| 1 | The slot's default credential | the long-lived token; the page's first action issues it, and the 28-day sign-in is the second ("when the token fails") | a token holds for a year and keeps an idle slot readable; a sign-in lapses 28 days after it is made, used or not |
| 2 | Reading the CLI's output | every terminal control sequence becomes a space, never nothing | the CLI draws spaces as cursor moves; nothing in their place glued a word onto the token |
| 3 | Keeping an issued token | only after one call with it (the usage probe's one-token message) answers 200 or 429; otherwise it is not written and the page says it was refused | a token that does not work never becomes what the slot runs on |
| 4 | A token refused in use | the app removes the token file; the slot runs on its sign-in if the login has not lapsed, and leaves assignment if it has (or there is none); the CTO is told in the automatic move's notice | #1431: a refused token held the slot until a person removed it by hand |
| 5 | How a refusal is seen | a turn's sign-in failure on a slot that ran on its token at the last poll: at once. The usage poll's call refused (401) two polls in a row: at the second | the messages call alone gives the probe a 401, so it is the token; two, so that one passing fault does not remove a working token |
| 6 | A standby sign-in | none: a slot is not kept signed in beside its token | a sign-in kept as standby lapses every 28 days, the chore the token ends; whatever sign-in is left is used when a token is refused |
| 7 | The automatic move's "nowhere to go" notice | also names the accounts whose usage cannot be read | 12-02: the notice said "none below 98%" while an account with room was unseen |

## 3. Alternatives

- **Keep-alive: a periodic real claude call on each idle slot, so the CLI refreshes its access token.** With the token as
  default, nothing needs it: the poll reads the token, and the token needs no refresh. A slot that fell back to its
  sign-in cannot be kept alive past the login's 28 days anyway.
- **Counting an account whose stored 7-day reset has passed as a move target without a reading.** It would not have
  found business: no reading meant no stored reset. The notice naming the unread accounts shows the gap to a person
  instead.
- **Refreshing the access token from the app.** The CLI is the one writer of the login file (fleet_watch I19). A second
  writer could leave it half-written.
- **Requiring the token's exact length (108).** The call before keeping it decides whether a token works, and a length
  Anthropic changes would not break issuing.
- **Removing a token at the first refused poll.** One passing fault would remove a working token, and only a person
  could issue it again.

## 4. Consequences

- Each slot needs a token issued once on the page, by someone who can approve with that slot's account. Until then it
  runs on its sign-in as before.
- A turn whose call fails to authenticate on the token still fails; the next one runs on the sign-in, or on another slot.
- The CTO is told of every token taken off. Re-issuing is a person's action on the page.
- s5q8nm still holds: a sign-in made on the page removes the slot's token. The page now calls it the way back when a
  token fails.
- Why kjw's token was refused on 10/28 is closed by the capture fix. The trial call keeps any other cause from reaching a
  slot.
- The token's prefix is not fixed to `oat01-`: Claude Code 2.1.332 and later may print `oat02-`. The capture takes two digits there,
  so raising the CLI pinned on the boxes (control-plane `claude_code_version`) does not stop a token from being issued.
