# 7p2mxa. A temporary partner signs in with their own Google account until their last day — the member registry opens the door — Decision Record

> Partly superseded 2026-10-21: a partner does not use the internal quvi. The login, the registry's door and everything else here stand.

> Date: 2026-10-08
> Affects: `../spec/web_auth.md` (I2 · §3 vocabulary) · `server/src/auth/{google-oidc-user.service,session.guard}.ts` · `server/src/db/schema/chat_user.ts` (`partner_until`) · `server/src/db/entities/chat-user.ts` · `server/src/db/repositories/ChatUserRepository.ts` · `server/src/modules/chat/{MemberSyncService,GithubLoginDirectory}.ts` · ADR [yf34q8](yf34q8-only-a-verified-daquv-google-account-gets-a-session.md) (§2 (1)) · issue #1172
> Supersedes: [yf34q8](yf34q8-only-a-verified-daquv-google-account-gets-a-session.md) §2 (1)'s "it refuses whatever the consent screen let through" as the whole rule — the domain is still the rule for employees, and a second clause admits a registry partner until their last day.

## 0. Summary / TL;DR

An outside collaborator on a short engagement is to use this app without a Workspace account. The login admitted
`@daquv.com` and nothing else (yf34q8). Now it also admits an address the member registry lists as a **temporary
partner** (`kind=partner`, `valid_until`), on or before that day, and asks the same question on
every request. Inside the app nothing else changes: the partner is an employee without grades, and what the internal
quvi shows them is its own row- and column-level rules' answer.

## 1. Context

- 2026-10-08, with control-plane: a partner may read internal code, filebox, the conversation's tools
  and the company's Claude, is invited to the GitHub org — "but not to the point of a Workspace account". The one
  thing that gave pause was the internal quvi, and that was settled by its own RLS/CLS: a person with no grade reads
  the ungraded tables, exactly as a gradeless employee does.
- The domain rule is a code constant on purpose (yf34q8: the company domain will not change). It is the wrong
  place for a person: a list of addresses with dates in the code or in a deploy variable would be known to this
  app alone, with no journal and no last day anyone else can see.
- The registry already knows people, their standing and a `contract_end_on`; the member sync already copies the
  registry into `chat_user` every hour, and the admin marker is already re-read on every request (I5).

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| (1) Who is admitted | An organization-domain address, as before — **or** an address whose `chat_user` row carries `partner_until` on or after today (Seoul). One rule, `GoogleOidcUserService.admits`, asked at login (`loadUser`) and on every request (`SessionGuard.authenticate`) | decided 2026-10-08 (the kind of person) / follows from I5 (per request) |
| (2) Where the fact comes from | The member sync writes `partner_until` from the registry's `kind=partner` rows (`valid_until`); an employee row gets null. The registry is the only writer, through its `partner_add` (gateway 3kq8vn); nothing in this app adds a partner | decided 2026-10-08 |
| (3) The last day | Inclusive; the day after, the next request is refused (`authenticate` → null → the login page) and the session row is not touched. The registry marks the row `left` the same morning, and the sync then marks the chat user gone, as for a leaver | follows from (1) |
| (4) The GitHub half | Unchanged (I17): the partner is an org member and goes through the GitHub login like everyone; the login report now finds a registry row and records their handle | follows from mn4k2t |
| (5) Inside the app | Nothing — no kind, no gate, no filtered list. Admin stays the marker (I5); a partner is ordinary unless someone marks them | decided 2026-10-08 ("제한을 둘 필요가 별로 없는듯") |
| (6) The refusal | The login page's one generic line, as for any refused address — the page does not say which addresses exist (yf34q8's account-enumeration note) | arbitrary |

## 3. Alternatives

- **An allowlist in the configuration** (`QPLAY_PARTNER_LOGINS`). Rejected for the reasons in §1: known to this
  app alone, no journal, no shared last day. The registry costs one column here.
- **Hide the internal quvi and the shared links from a partner.** Considered first; dropped once the
  engine's own rules were read — an ungraded person already gets only the public tables, and the shared material
  is what may be shared with anyone invited this way.
- **Evaluate the last day at login only.** A 12-hour sliding session would outlive the engagement by up to a day;
  per request costs one indexed read for a non-domain address and nothing for an employee.
- **A session kind written into `spring_session`.** The row carries only the email by design (I6); a kind there
  would be a second copy of a registry fact.

## 4. Consequences

- Before the first partner can sign in, two things outside this repository must be true: the registry row exists
  (`partner_add`, admin only) and the Google consent screen of the app's OAuth client admits non-Workspace
  accounts (it is Internal today; control-plane tracks it on #1172). The server-side check stays the line of
  defense either way (I2).
- A partner appears wherever `chat_user` is listed: the staff roster file a conversation gets, the people screens,
  notification recipients. By decision (5) that is intended.
- The gateway's "active employee" predicates still exclude a partner, so the access-gateway tools (GWS, registry
  writes) refuse them — that boundary is the registry's, not this app's.
- `chat_user.type` was not reused for the kind: it is Google Chat's `HUMAN`/`BOT`.
