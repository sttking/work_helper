# wn3k7p. The session cookie slides with use — a login ends 12 hours after the last request, not 12 hours after login — Decision Record

> Date: 2026-10-09
> Affects: `../spec/web_auth.md` (I13) · `server/src/auth/session.guard.ts` · `server/src/auth/session.ts`

## 0. Summary / TL;DR

The web session had two clocks. The row in the database expired 12 hours after the last request; the cookie expired
12 hours after login, and was never re-issued. The cookie's clock won, so a person working through the day logged in
again once or twice a day. Now every admitted request re-issues the cookie with a fresh 12-hour max-age, so the
cookie and the row keep the same clock: the login lasts while it is used and ends 12 hours after the last request.

## 1. Context

- On 2026-09-19 The cookie was given an expiry (12 hours, #378): a cookie without one lives only until the
  browser closes, and fully quitting the iPhone home-screen app discarded it. The expiry was set once, at login
  (web_auth I13 as then written).
- The row's expiry already slid with use (`SpringSessionRepository.touch` on every admitted request), as Spring
  Session's did. Nothing re-issued the cookie, so the row outlived the cookie by however long the person kept
  working.
- 2026-10-09, in chat, on the two clocks being told: "쓰는 동안 연장되게 하자".

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| (1) The cookie's clock | Re-issued with a fresh 12-hour max-age on every request the guard admits, in the same step that touches the row (`SessionGuard.authenticate`) | decided 2026-10-09 |
| (2) The length | 12 hours, unchanged, for both the cookie and the row | follows from #378 |
| (3) What ends a login | 12 hours without a request, logout, or the row being deleted (a leaver, a partner's last day, an operator's `delete`) — not the time since login | follows from (1) |
| (4) A refused request | Sets no cookie: a request the guard rejects leaves the browser as it was | follows from (1) |

## 3. Alternatives

- **A longer fixed expiry** (a day, a week). Rejected: it would still cut a person mid-work at some hour of the day,
  and the session row holds the Google ID token in plaintext (I13), so a longer fixed life lengthens that exposure
  for everyone, including people who stopped using the app.
- **Re-issue only when the cookie is older than some fraction of its life.** Rejected: the cookie carries only the
  session id, so its age is not known to the server; the row's `last_access_time` could stand in, but that adds a
  number to choose for no gain — a `Set-Cookie` header per request costs nothing measurable.

## 4. Consequences

- A person who uses the app every day no longer logs in at all; one who stops for 12 hours logs in once.
- Every admitted response carries a `Set-Cookie` header. The cookie is HttpOnly and SameSite=Lax as before; nothing
  about its attributes changes but the max-age's start.
- The exposure window of a stolen session row is now 12 hours from the last use rather than from login — shorter for
  a person who stopped, the same for one who keeps working.
