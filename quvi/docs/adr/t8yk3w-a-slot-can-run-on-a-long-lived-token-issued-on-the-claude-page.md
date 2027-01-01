# t8yk3w. A slot can run on a long-lived token, issued on the Claude 사용량 page, instead of a 28-day login — Decision Record

> ⚠️ **Partially superseded by ADR [s5q8nm](s5q8nm-a-sign-in-takes-the-slot-back-from-its-long-lived-token.md)** (2026-10-29) — the last consequence below: a successful sign-in of the slot now removes the long-lived token. Everything else holds.
>
> ⚠️ **Partially superseded by ADR [wq5t8h](wq5t8h-a-slots-long-lived-token-is-its-default-checked-when-issued-and-taken-off-when-refused.md)** (2026-12-02) — the token is the slot's default credential rather than an option. An issued token is kept only after a call with it succeeds. A token refused in use is taken off by the app instead of by hand. Everything else holds.

> Date: 2026-10-13
> Affects: `../spec/claude_agent_harness.md` (I18) · `../spec/fleet_watch.md` (I7, I19, C8, §5) · `server/src/modules/claude/ClaudeCredentials.ts` · `server/src/common/ClaudeLoginService.ts` · `server/src/bin/claude-p.ts` · `sandbox/agent-session/daemon.mjs` · `sandbox/agent-session/session-core.mjs` · `server/src/modules/claude/ClaudeUsageClient.ts` · `server/src/modules/fleet/FleetAlertEvaluator.ts` · `server/src/controllers/claude-auth-admin.controller.ts` · `web/src/islands/claude-auth.tsx`
> Relation: partly supersedes [qp0051](./qp0051-slot-login-shared-session-state-not.md) §3 (the token in env, rejected) and [qp0003](./qp0003-claude-account-slots.md) §3 (setup-token, rejected with the credential bank). Issue #1233.

## 0. Summary / TL;DR

A slot's login lapses 28 days after its sign-in whatever its use, so with five slots someone signs in
roughly every six days. `claude setup-token` issues a token for a year, and the CLI runs on it when it is given as
`CLAUDE_CODE_OAUTH_TOKEN`. So the account management gets a second button beside the login — 장기 토큰 발급 (1년) —
that runs `claude setup-token` through the same link-and-code flow and writes the printed token into the slot's own
directory, `.long-lived-token.json` (600). Whatever starts claude for the slot — the headless runner and the conversation
sandbox's session daemon — reads that file at start and hands the CLI the token. A slot without the file runs on its login
exactly as before, so the deploy changes nothing until someone issues a token, and slots move one at a time. The usage
poll reads the same file; the fleet alerts announce a token 14 days before its year ends.

## 1. Context

- **A refresh does not move the login's expiry — measured again 2026-10-13.** A login refreshed by hand with the
  request the old claude-tracker sent (form-encoded, no `scope`) came back `200` with a new refresh token, and
  `refresh_token_expires_in: 1133732` — exactly the old `refreshTokenExpiresAt` (2026-10-26 07:15:41 UTC, within 0.3 s).
  Whether claude-tracker's logins outlived 28 days in 2026-03…06, as is remembered, cannot be checked (no logs remain); if
  they did, the policy changed since. Either way the app cannot keep a login alive.
- **`claude setup-token` — measured 2026-10-13 (CLI 2.1.296).** It prints an OAuth URL (`scope=user:inference`), takes
  the code on stdin and prints `Your OAuth token (valid for 1 year): sk-ant-oat01-…` (108 characters) once; it stores
  nothing. Under a pty the code and its Enter must be written apart — written at once, the Enter is taken as part of the
  paste and nothing happens — and the URL wraps at the pty's width.
- **What the token reaches — measured 2026-10-13.** With it alone: `claude -p` answers; `/v1/messages` answers 200 with
  every `anthropic-ratelimit-unified-*` header the usage poll reads; `/api/oauth/profile` answers 403. The profile is
  best-effort in the poll already: a reading belongs to the slot's own email when it cannot be read, and the
  plan and tier stay blank.
- **The CLI takes `CLAUDE_CODE_OAUTH_TOKEN` over the login file** of its configuration directory (Claude Code's
  documented authentication order: the env token comes before the `/login` credentials). The directory stays the slot's
  for everything else — sessions, skills, memory.
- qp0051 §3 rejected the token in env because "it needs a person to mint a token per account, and it replaces a login that
  works". The login no longer works for more than 28 days, and minting once a year is what replaces minting every 28
  days.

## 2. Decision

| Decision | Value | Basis |
|---|---|---|
| (1) Where the token lives | `<slot dir>/.long-lived-token.json` — `{token, createdAt, expiresAt}` (epoch ms), mode 600, written whole under a temporary name and renamed | The slot directory is already where the slot's secret lives, on the runner's box, mounted only where the slot is (qp0003 decision 6). No new key, no DB column, no deploy configuration. Decided 2026-10-13 with this record |
| (2) How it is issued | The 계정 관리 page's 재로그인 section, button 장기 토큰 발급 (1년): `claude setup-token` under `script` (width 500), the same link → approve → code flow as the login; the printed token is written into the slot, and the process output, which held it, is emptied | No one copies a token by hand. Decided 2026-10-13 with this record |
| (3) Who uses it | Whatever starts claude for the slot reads the file when it starts claude and sets `CLAUDE_CODE_OAUTH_TOKEN`: `bin/claude-p.ts` (every headless call, on the box and in an edit sandbox) and the session daemon (each session open) | Read where claude starts, so the server never holds the token, it never travels in an argument or a request, and a token issued a moment ago is used by the next call |
| (4) A slot without one | Runs on its login file, unchanged | The deploy switches nothing — a working slot must not stop because this change shipped; slots move one at a time as someone issues each. Decided 2026-10-13 with this record |
| (5) The usage poll | Reads the token file first; where there is one it is the slot's credential. Its expiry is both the token's and the login's expiry. A row says `longLived`. A file that is there but cannot be read, does not parse or holds no token is a problem word in the poll (`credentials_unreadable` / `credentials_malformed`), while `claude-p` and the session daemon then run the slot on its login file **on purpose** — the poll does not read the login for that slot | The usage must be read with what claude runs with; a broken file must not stop a slot whose login still works, and the problem word is what shows the file needs a person |
| (6) A lapsed token | Its own problem word, `long_lived_expired`; the same two fleet conditions under the same keys (`usage:<account>:login`, `…:login-lapsed`) in the token's words | Unchanged in shape from the login's own two conditions |
| (7) The warning window for a token | **14 days** | One notice a year, and room for whoever issues the next token to be away. Decided 2026-10-13 with this record |
| (8) The account's email | Not learned from the token (no profile); the slot keeps the email its last sign-in recorded, and the issue says so when it has none | The usage poll's fallback: the slot's own email when the profile cannot be read |

## 3. Alternatives

- **The token sealed in the database** (as `github_user_token`, with a new key). A new secret in the deploy, and the
  server would hold the token and send it with every call; the file needs neither.
- **The server reads the file and puts the token into each call's env.** The token would cross from the runner's box to
  the server and back on every call, and into `docker exec -e` arguments, visible in the box's process list.
- **Writing the token into `.credentials.json`.** A second writer to the CLI's own file, which the app never does (it only reads the login file); a CLI still holding the old login could write it back.
- **Pasting a token minted elsewhere.** Simpler, but someone copies a year-long credential through a clipboard and a
  form field; the link-and-code flow never shows it to anyone.
- **Switching every slot at once, the login removed.** One deploy would have to come with five tokens issued at the
  same moment, or the slots stop. Removing the login path is left until every slot runs on a token.
- **Keeping the login and its 28 days.** A sign-in every six days somewhere, and a slot down whenever one is missed.

## 4. Consequences

- A slot on a token needs a person once a year, not every 28 days; the fleet alert tells them two weeks ahead.
- The plan and tier of a token's account are blank on the page (the profile is out of its scope).
- The model running in a sandbox can read the token from the session's env, as it can already read the slot's
  `.credentials.json` from the mounted directory; the exposure is the same one qp0003 decision 6 bounds to one slot.
- A session already open keeps the credentials it opened with; a token issued while it is open is used from its next
  open.
- Two slots on one account still give the account the expiry that lasts longest (ClaudeUsageClient); a slot moved to a
  token beside one still on a login can hide that login's warning until it too is moved.
- `claude auth status` on the card still describes the login file; a slot with a token shows the token's expiry instead.
- Which account a token belongs to cannot be checked: the profile is out of its scope, and the slot keeps the email of
  its last sign-in (8). A slot re-created under the same name reuses its directory, and with it the token there.
- There is no way in the app to remove a token or go back to the login. Signing in again does not displace a token in
  use — the CLI takes the env token over the login file; the file is removed on the box by hand.
