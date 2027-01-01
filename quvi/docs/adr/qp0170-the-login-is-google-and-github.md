# qp0170. The login is Google and GitHub: both accounts beside 로그아웃, and 로그아웃 ends both — Decision Record

> Partly superseded 2026-09-30 by [qp0190](qp0190-themes-and-a-settings-screen.md): §2 (1) on the rail — the two accounts are a card that rises over the avatar, not lines beside 로그아웃. The rest stands.
> ⚠️ **Partially superseded by ADR [mn4k2t](mn4k2t-no-session-without-the-github-login.md)** (2026-10-01) — §2 (2): there is no "GitHub 연결 안 됨 · 연결" link, since no page is drawn for a session without its GitHub login. Where the accounts show, logout ending both, and a session's own end leaving the connection (§2 (1), (3), (4)) stand.
> Date: 2026-09-30
> Affects: `../spec/web_auth.md` (I17, the logout contract) · `../spec/github_pr.md` (I1a) · `../spec/console_chat.md` (I40) · `server/src/controllers/{login,github-connect,home}.controller.ts` · `server/src/console/{frame,frame-user}.ts` · `server/src/config/web-view-model.advice.ts` · `server/src/modules/webchat/ChatContextService.ts` · `web/src/home/More.tsx` · `web/src/chat/composer.tsx` · ADR [qp0149](qp0149-github-connect-is-a-step-of-login.md) (§2 (4), §4's last line)

## 0. Summary / TL;DR

Since [qp0149](qp0149-github-connect-is-a-step-of-login.md), logging in connects GitHub, so the login is a Google login plus a
GitHub login. The GitHub account shows under the Google one beside 로그아웃, in the rail and on the more page's line, and
로그아웃 ends the GitHub connection with the session. The more page's GitHub row (with its end time and 끊기) and the
chat status line's GitHub item are gone.

## 1. Context

- **Three places said one thing.** The more page had a row "@login 로 연결됨 · 3/30 까지" with 끊기, the chat status
  line had "GitHub @login" ("더보기에서 끊기"), and the rail had only the Google account with 로그아웃.
- **로그아웃 did not end the connection.** It deleted the session. The stored connection renewed itself for up to 6
  months, and only the more page's 끊기 ended it.
- **The reading (2026-09-30):** logging in is logging in to both, so logging out is logging out of both. Then
  the only place a connection needs is beside 로그아웃, and a separate 끊기 and end time are noise.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Where the accounts show | The GitHub login under the Google account, beside 로그아웃: the rail's `side-me`, and the more page's line for the phone (which has no rail). Only when the connect is configured | decided 2026-09-30 | The login is both |
| (2) No connection | The same place shows "GitHub 연결 안 됨 · 연결", which starts a connect. A connect's outcome shows as a line under the more page's line | decided 2026-09-30 on (1); the wording is arbitrary | A connect at login that fails does not undo the login ([qp0149](qp0149-github-connect-is-a-step-of-login.md) (3)), so the way back has to stay somewhere |
| (3) 로그아웃 | Deletes the session, then ends the GitHub connection of the email the session named (memory and store; not revoked at GitHub, as before). A failure to end it is logged and does not stop the logout | decided 2026-09-30 | Logging out of both |
| (4) A session that ends by itself | Leaves the connection | decided 2026-09-30 | A conversation from Google Chat acts on GitHub as the person with no web session. Ending the connection with every 12-hour session would stop it twice a day |
| (5) Removed | The more page's GitHub row (end time, 끊기), `POST /github/disconnect`, the chat status line's GitHub item | decided 2026-09-30 | (1) and (3) cover them |

## 3. Alternatives

- **Keep 끊기 on the more page.** Two ways to end one login, one of them hidden in a menu. With (3) nobody needs it.
- **End the connection when the session expires too.** It would read as one login, but it would stop Google Chat's
  GitHub work every 12 hours (4).
- **Make the connect a gate of the login.** [qp0149](qp0149-github-connect-is-a-step-of-login.md) (3) rejected it: a
  mismatch with the member registry would lock a person out of the app. (2) keeps the way back instead.

## 4. Consequences

- After 로그아웃, a conversation from Google Chat has no GitHub until the person logs in on the web again. That is
  what logging out of GitHub means.
- A 로그아웃 whose session had already expired names no one, so it ends no connection. It clears the cookie as before.
- The end of a connection is no longer shown anywhere. Whether `GITHUB_USER_TOKEN_KEY` is set in production
  ([qp0149](qp0149-github-connect-is-a-step-of-login.md) §4) can no longer be read off the more page; it shows as
  connections that end at every deploy.
