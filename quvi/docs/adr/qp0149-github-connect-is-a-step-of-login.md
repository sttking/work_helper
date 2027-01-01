# qp0149. Connecting GitHub is a step of logging in, and the connection outlives the login — Decision Record

> ⚠️ **Partially superseded by ADR [b4n7qk](b4n7qk-the-speakers-github-token-is-an-oauth-app-token.md)** (2026-10-22) — §2 (5) and §1's refresh-token lifetime: the token no longer expires, so a connection ends only when the person logs out or reconnects.
> Partly superseded 2026-10-28: what b4n7qk took from §2 (5) is given back — the connection ends with its refresh token's expiry, which the access token's 8 hours are refreshed against.
> Partly superseded 2026-09-30 by [qp0170](qp0170-the-login-is-google-and-github.md): §2 (4), the more page's row and its end time, and §4's "the more page's connect and disconnect stay" — the GitHub login shows beside 로그아웃, and 로그아웃 ends the connection. The rest stands.
> ⚠️ **Partially superseded by ADR [mn4k2t](mn4k2t-no-session-without-the-github-login.md)** (2026-10-01) — §2 (2) and (3): a failed connect lands on the login page, not the more page, and the connect is a gate — no session reaches the app without it. When and how it runs (§2 (1)) and the connection's lifetime (§2 (5)) stand.
> ⚠️ **Partially superseded** (2026-11-10) — §1's "decisions recorded as their own GitHub review" as something the connection acts for: decisions are no longer written to GitHub. The connection still acts for the rest of §1's list and for a `Close` on the person's own request.

> Date: 2026-09-29
> Affects: `../spec/web_auth.md` (I17) · `../spec/github_pr.md` (I1a) · `server/src/controllers/{login,github-connect,home}.controller.ts` · `server/src/modules/github/GithubUserTokenService.ts`

## 0. Summary / TL;DR

After a Google login, a person with no live GitHub connection goes through the App's authorization and then lands where
the login was going. A kept connection renews itself, so this adds a hop at the first login and none after.

The more page shows when the **connection** ends. Before, it showed when the access token expired, 8 hours after a
connect ("14:46 까지"). That read as the connection dying within the day, sooner than the 12-hour login.

## 1. Context

- **The connection was a separate chore.** A person connected GitHub by hand from the more page.
  Until they did, everything that acts as them on GitHub had no one to act as:
  - the conversation sandbox's `gh` and `git`;
  - decisions recorded as their own GitHub review;
  - the "내 업무" issue list.
- **The row read as shorter than the login.** It printed the access token's expiry: GitHub gives 8 hours, while a login
  lasts 12 hours (`web_auth.md` I13). A kept connection does not end then. With `GITHUB_USER_TOKEN_KEY` set, the refresh
  token is stored and the access token is renewed without the person for up to 6 months. Only without the
  key does the connection live in memory and end at a restart.
- Every employee has a GitHub account (decided 2026-09-29).

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) When | Right after a Google login, when the GitHub connect is configured and the person has no usable token | decided 2026-09-29 | The login is the one moment everyone passes through |
| (2) Where to land | Where the login was going. A failed connect lands on the more page with its reason, as a connect from there does | decided 2026-09-29 | A failure needs its reason and the button; a success needs nothing |
| (3) Not a gate | A failed, refused or uncheckable connect does not undo the login. Nothing is refused for lack of a connection that was not refused before | decided 2026-09-29 | The identity check behind a connect is unchanged. A mismatch there must not lock a person out of the app |
| (4) The row | "연결됨 · <end>": the refresh token's expiry when the connection renews itself (stored refresh token), otherwise the access token's. Within a day it is a time (`HH:mm`), after that a date (`M/d`) | decided 2026-09-29 on showing the connection; the day boundary is arbitrary | A time of day alone reads as "today" |
| (5) Lifetime | Unchanged: the login stays 12 hours (I13) and a kept connection lasts until GitHub's refresh token expires. The connection outlives the login | measured (GitHub: 8 h access, 6 months refresh) | The connection lasting at least as long as the login was the point |

## 3. Alternatives

- **Make the connection a condition of every request.** A lost connection would bounce people mid-work, and the
  connect's identity check would become a way to be locked out. Asking once at login gets the connection for everyone
  who can have one.
- **Stretch the login to match the connection.** The login's 12 hours is its own decision (I13, 2026-09-19). The
  connection is what was short, and on screen only.
- **Drop the time from the row.** Without the store, the connection really does end when the access token expires, and
  the row should say so.

## 4. Consequences

- The first login after this change sends everyone without a stored connection through GitHub once. Someone who has
  authorized the App before sees no consent screen.
- **The long connection depends on `GITHUB_USER_TOKEN_KEY` in production.** Without it the row keeps showing a time
  within 8 hours, and every restart (every merge to `main`) ends every connection. The next login then asks again.
- The more page's connect and disconnect stay as they are.
