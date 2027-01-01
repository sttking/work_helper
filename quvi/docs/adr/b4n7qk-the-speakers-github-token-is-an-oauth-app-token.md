# b4n7qk. The speaker's GitHub token is an OAuth App token — a person's connection reaches what they can do on GitHub — Decision Record

> Partly superseded 2026-10-28: (3) the expiry and refresh columns are used again, and the premise that the token has no expiry and no refresh token — the OAuth App's token expiration is on, so the token lasts 8 hours and is refreshed. (4) and (10) stand with a new reason; (9) now tries a refresh before it ends the connection. The rest stands.

> Partly superseded 2026-12-14: (2) the scope is `repo read:org workflow admin:org`. The rest stands.

> Date: 2026-10-22
> Affects: `../spec/github_pr.md` (I1a, I1c) · `../spec/web_auth.md` (I17, I17a) · `../cp_share/deployment.md` · `server/src/modules/github/{GithubUserTokenService,GithubOAuthClient,GithubOAuthHttpClient,TokenCipher}.ts` · `server/src/config/{env,PrProperties}.ts` · `server/src/db/schema/github_user_token.ts` · `server/src/common/GithubPrService.ts` (`listInstallationRepos`) · `server/drizzle/0069_github_oauth_app_token.sql` · `server/src/modules/chat/MemberSyncService.ts` · ADR [qp0149](qp0149-github-connect-is-a-step-of-login.md) (§2 (5))
> Supersedes: [qp0149](qp0149-github-connect-is-a-step-of-login.md) §2 (5) — a connection does not end with a refresh token's expiry

## 0. Summary / TL;DR

A person's connection to GitHub is now an **OAuth App** access token, not a GitHub App user token. It reaches what the
person can do on GitHub (within `repo read:org workflow`), wherever that is — not only where `q-play-agent` is
installed. Because that token never expires and has no refresh token, **ending a connection revokes it at GitHub**.
Every stored connection is dropped by the migration, and the next login connects again. Issue #1341.

## 1. Context

- **#1231 (2026-10-13) decided the conversation's GitHub reach is not limited to the company's organization**: an
  outside open-source repository or one's own earlier work can be brought in; splitting work and personal accounts is
  each person's business; members are trusted, and the conversation and the clone are on record.
- **The build did not match.** A GitHub App user token reaches *the person's permissions ∩ the App's ∩ where the App is
  installed*. #1340: a `daquv-legacy` member could not see that organization's repositories because the
  App was not installed there; it was worked around by making the App public and installing it. `daquv-labs`, personal
  accounts and outside organizations are still write-blocked and read public only.
- **`gh api /orgs/<org>/memberships/<me>` needs `read:org`**, which a GitHub App's token cannot be given.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Credential | An **OAuth App** access token. The speaker connection (login, relay, `gh`/`git` for the conversation, every call made as a person) uses it; nothing else changes hands | decided 2026-10-22 | #1341. The reach is the person's, which is what #1231 decided |
| (2) Scope | `repo read:org workflow` | decided 2026-10-22: "as far as that person's permissions go; there is no reason to limit it — the sandbox is the same" | `repo` is required. `read:org` for organization membership lookups. `workflow` so a push may touch `.github/workflows` |
| (3) Kept by | `github_user_token` keeps one sealed token per email. The expiry and refresh columns become **unused but stay**: a row is written with the far-future expiry `9999-12-31` and no refresh pair. A later deploy drops them | decided 2026-10-22 | An OAuth App token has no expiry and no refresh token. The migration runs while the old slot serves and a rollback runs old code against the table, so it is expand-only; old code reads a new row as a valid token that needs no refresh. Making the columns nullable instead would be read as expired and deleted |
| (4) Ending a connection | Logout revokes the token at GitHub (`DELETE /applications/{client_id}/token`), then the row goes. A new connect revokes the token it replaces (unless GitHub handed out the same one). A revoke that fails is logged, and the local connection ends all the same | decided 2026-10-22 | The token does not expire, so leaving it alive at GitHub is leaving a standing credential. Unlike the previous policy the gain is not "small within 8 hours" |
| (5) Other uses of the App | `q-play-agent` and the automation App are unchanged: webhooks, calls with no speaker, the sandbox's read-only installation token | decided 2026-10-22 | #1341 — only the speaker's token changes |
| (6) Moving over | The migration deletes every stored connection (`DELETE` only). The login gate (ADR mn4k2t) sends each person through the OAuth App at their next login. A row the old slot rewrites during the overlap holds an App token; GitHub answers 401 for it and (9) ends it | decided 2026-10-22 | An old row would otherwise be read as an OAuth token |
| (7) Configuration | `QPLAY_GITHUB_OAUTH_CLIENT_ID` / `QPLAY_GITHUB_OAUTH_CLIENT_SECRET`, in the prod env by hand. The App's former `QPLAY_GITHUB_APP_CLIENT_*` are no longer read. `QPLAY_GITHUB_USER_TOKEN_KEY` is unchanged | decided 2026-10-22 | The two apps must not be confused in the env |
| (8) Repository choices | The org-activity settings' list, which a user-to-server token read from `/user/installations/{id}/repositories`, is for a speaker `GET /user/repos` narrowed to `daquv-core` | decided 2026-10-22 | That endpoint takes only a GitHub App token. A notice still arrives only for a repository the `q-play-agent` App is installed on, so a choice may be one that never notifies |
| (9) A dead token | A **401** for the speaker's own token (the relay, every `GithubPrService` call, the trigger's repository check) ends the connection without revoking: the row goes and the login gate sends the person through the connect again. Only the token that was refused ends it | decided 2026-10-22 | No expiry ends a token a person revoked at GitHub or GitHub revoked (an OAuth token unused for a year). Otherwise the gate counts it as connected and every call fails until logout |
| (10) A leaver | The hourly member sync disconnects and revokes the token of every **employee** the registry lists as not active. A partner is left: their admission ends with their last day (ADR 7p2mxa) | decided 2026-10-22 | The 6-month refresh used to bound a leaver's token; now nothing does |

## 3. Alternatives

- **Keep the GitHub App and install it everywhere.** It would have to be installed by each organization's Owner, and
  could never reach a personal account or an outside organization.
- **A fine-grained personal access token per person.** A person would create and paste it, and it too is bounded by
  what the person selected. A connection through the login is one click.
- **Let each person keep the token without revoking it.** The previous policy. With no expiry it would
  leave one credential per person alive at GitHub for as long as the person's grant exists.

## 4. Consequences

- **Order of the deploy matters.** (1) Create the OAuth App under `daquv-core` (callback `https://q-play.daquv.com/github/callback`).
  (2) Place both env values: without them "Connect GitHub" is off, the login has no GitHub step and the conversation's
  GitHub work stops (the same fail-open the flow always had). (3) **An Owner checks each organization's OAuth App access
  policy** (`daquv-core`, `daquv-legacy`, `daquv-labs`: `settings/oauth_application_policy`) and approves the app where the
  restriction is on — otherwise every new token loses that organization's private repositories the moment this deploys,
  which is less than works today. control-plane cannot measure that setting. (4) Merge. (5) Tell everyone they connect
  GitHub again at their next login.
- **The columns are dropped in a later deploy**, once this one is on production and no earlier release is a rollback target.
- A session that ends by itself still leaves the connection (web_auth I17a): the token lives on, sealed, until the person
  logs out, reconnects, leaves (10) or GitHub refuses it (9). That was a bounded 6 months before. A token revoked at GitHub
  is noticed at the next call, not by polling.
- While the slots overlap, a disconnect or reconnect on one slot leaves the other holding the old token in memory; its
  next call is answered 401 and (9) ends the connection there, which a person at that moment meets as a login.
- The old App tokens in the dropped rows are not revoked; they expire within 8 hours, and their refresh tokens cannot be
  used once the app no longer holds the App's client secret.
- The `q-play-agent` installation on `daquv-legacy` and the App's public setting were a workaround for #1340; they are no
  longer needed. Whether to keep them is left open (#1341).
