# mn4k2t. No session reaches the app without its GitHub login, and a check that fails refuses — Decision Record

> ⚠️ **Partially superseded** (2026-10-03) — §4's "a person whose GitHub login does not match the registry cannot use the app": the GitHub login is no longer compared with the registry, so there is no such lock-out. The gate itself stands.

> Date: 2026-10-01
> Affects: `../spec/web_auth.md` (I17, I17a) · `server/src/auth/{session.guard,page-navigation.filter}.ts` · `server/src/controllers/{auth,login,github-connect,home}.controller.ts` · `server/src/console/frame.ts` · `server/src/common/GithubPrService.ts` · `server/src/modules/github/{GithubRelayService,GithubRelayTurnService}.ts` · `orchestrator/CLAUDE.md` · `web/src/home/More.tsx` · ADR [qp0149](qp0149-github-connect-is-a-step-of-login.md) (§2 (2), (3)) · ADR [qp0170](qp0170-the-login-is-google-and-github.md) (§2 (2))
> Supersedes: [qp0149](qp0149-github-connect-is-a-step-of-login.md) §2 (2) and (3) — a failed connect no longer lands in the app, and the connect is now a gate · [qp0170](qp0170-the-login-is-google-and-github.md) §2 (2) — there is no "GitHub 연결 안 됨 · 연결" link

## 0. Summary / TL;DR

The login was already "Google and GitHub" in name (qp0170), but a Google session with no GitHub login still reached
every screen, each of which then failed at its first GitHub call. Now it does not: with the GitHub login configured, a
session reaches nothing but the GitHub login itself until that half exists. A failure lands on the login page with its
reason; a check that throws is refused rather than let through. The connect link, the avatar's dot and the more page's
notice are gone, because no page can be drawn for a session that would need them.

## 1. Context

- With "Connect GitHub" on, every GitHub call made for a person uses that person's token, with no App fallback
  (`GithubPrService.fetchInstallationToken`). Without it: 홈's 내 작업 and the rail's badges, the
  issue and PR screens, 이슈 배정, 알림 [답장], a deploy tag, and in the chat the repositories picked for a
  conversation (cloned as the speaker before the turn) and every `gh`/`git` in its sandbox — all refused. What is left
  (공지, the 배포 board, the archive, a GitHub-less conversation) is not what the app is for.
- qp0149 (3) kept the connect off the gate so that a mismatch with the member registry could not lock a person out. On
  2026-10-01 the registry's only two rows without a GitHub login were rows with no email, team or title either; it was
  confirmed neither is a registered employee.
- 2026-10-01, in chat: "GitHub 없이 들어와서 뭘 할 수 있는데" — and, on a check that throws: an authentication
  gate that opens when it cannot decide is not a gate.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| (1) The gate | With the GitHub login configured, `SessionGuard` refuses a session whose person holds no usable GitHub token, on every guarded handler, admins included | decided 2026-10-01 |
| (2) The exception | Only the GitHub login itself (`/github/connect`, `/github/callback`) is reached with a Google session alone | follows from (1) |
| (3) A refused navigation | Goes through the GitHub login and comes back to where it was going. A fetch gets 401, which an island reads as "log in again" | arbitrary (the redirect rather than a page) |
| (4) A failed GitHub login | Lands on the login page with its reason, a GitHub login button back to where it was going, and 로그아웃 (for the wrong Google account). Never the more page: it is inside the gate and would send it straight back | decided 2026-10-01 on landing outside the app; the wording — arbitrary |
| (5) A check that throws | Refused: a navigation gets a 503 page that says so with the same address to try again; a fetch gets 503; right after a Google login it lands on the login page saying so. It is not sent to GitHub — GitHub is not what failed | decided 2026-10-01 (fail closed) |
| (6) A refresh GitHub refuses | No token, as before — the GitHub login is asked for again | unchanged |
| (7) Removed | The rail card's "GitHub 연결 안 됨 · 연결", the avatar's dot, the more page's connect link and its `?github=` notice | follows from (1) |
| (8) The bot's guidance | "GitHub 로그인이 없어요 — console 에 다시 로그인하면 GitHub 로그인까지 이어져요" — a conversation from Google Chat has no web session and can still find the GitHub login ended (logout, an expired refresh) | arbitrary wording |

## 3. Alternatives

- **Keep the session open and show what does not work.** What does not work is nearly everything, one failure at a
  time; the person learns the cause from the twentieth error rather than from the login.
- **Let a check that throws through, as I17 did for the step at login.** The gate would then be exactly as strong as
  the token store is healthy. A store that fails also fails every GitHub call, so letting the session through buys
  nothing but screens of errors.
- **Exempt the people with no GitHub login in the registry.** The registry had none who are employees (§1). A new
  employee without a GitHub login is a registry matter, not a hole in the login.
- **Create no session until GitHub succeeds.** Cleaner on paper, but the GitHub callback checks the person who started
  it against the session (`GithubConnectController`); a pending half-login would need its own store and cookie.

## 4. Consequences

- Right after this deploys, a person whose GitHub login is missing (never connected, or ended) goes through GitHub's
  authorization at their next page. One already authorized passes it without a click.
- A person whose GitHub login does not match the registry cannot use the app until the registry or the GitHub
  account is corrected. That is the lock-out qp0149 (3) avoided, accepted on purpose.
- When the token store is down, nobody gets past the gate; the 503 page says so.
- Dev, where the GitHub login is not configured, is unchanged.
- The step at login and the gate read the same token (`GithubUserTokenService.current`), so a refresh near expiry
  happens inside a request — as it already did for that request's first GitHub call.
