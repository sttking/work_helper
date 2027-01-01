# 9tqx2c. The app keeps no copy of the GitHub login — OAuth's answer first, the member registry in memory after it — Decision Record

> Date: 2026-10-03
> Affects: `../spec/issue_tasks.md` (매핑) · `../spec/claude_agent_harness.md` (env passthrough) · `server/src/modules/chat/{GithubLoginDirectory,MemberSyncService}.ts` · `server/src/db/entities/chat-user.ts` · `server/src/db/repositories/ChatUserRepository.ts` · `server/src/modules/issue/IssueTaskService.ts` · `server/src/modules/gateway/{GatewayPrRecordService,GatewayPreviewReviveService}.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/{webchat/WebChatService,urgent/UrgentAlertService,claude/ClaudeMailFilterService}.ts` · ADR [qp0007](qp0007-member-sot-qplay.md)
> Supersedes: [qp0007](qp0007-member-sot-qplay.md) — the GitHub login among the member facts copied into `chat_user`

## 0. Summary / TL;DR

`chat_user.github_login` was an hourly copy of the member registry's login. The login a person proves
with OAuth is now the source, and the gateway writes it into the registry; the copy here could only be up to an hour behind
both. Now nothing reads or writes it: a person's login is the one OAuth proved if they are connected
(`github_user_token`), else the registry's, held in memory and read again at once on a miss. The column is dropped in a
later change. Issue #1070.

## 1. Context

- **Why the copy existed.** ADR qp0007 put the registry's facts into `chat_user` so that "my work", the assignee
  candidates and the DMs keep working while the gateway is down. That reason covers the sync as a whole; it did not
  single out the login.
- **What changed.** The GitHub login is now a step of logging in (mn4k2t), and its OAuth answer is the source.
  For anyone connected, `github_user_token` already holds the freshest value there is, and a copy taken an
  hour ago can only disagree with it.
- **How often the registry changes.** Rarely. The point made (2026-10-03): reading it often is not needed, but a new hire must not wait long before the app knows them.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) A person's login | The one OAuth proved (`github_user_token`), else the member registry's | decided 2026-10-03 | OAuth is the source; the registry carries it for those who have not connected |
| (2) Where the registry's logins live | In memory, from `GET /api/v1/members?status=all`. The hourly member sync's read replaces them | decided 2026-10-03 | The registry changes rarely; no database copy is needed to read it |
| (3) A miss | A person or login not found reads the API again at once, at most once a minute | decided 2026-10-03 · the minute is arbitrary | A new hire is known without waiting for the hour; a webhook naming a bot or an outside contributor must not read the API every time |
| (4) A failed read | The last list stays in use. Before any read has succeeded, only connected people's logins are known | implementation judgement | qp0007's availability, kept for the case it mattered — a gateway outage — except right after a boot |
| (5) The column | Neither read nor written from this change; dropped by a later change once this one is on prod | measured | `deploy_runtime.md` I12: a drop is its own change, after the old slot no longer reads it |

## 3. Alternatives

- **Keep the copy** (the "둔다" side of #1070). Since OAuth became the source it is the stalest of the three places the login lives.
- **Read the API on every use.** The roster file is written on every conversation turn and the webhooks name logins on
  every event; every gateway hiccup would empty them.
- **Keep the logins in memory but refresh only hourly.** A new hire would wait up to an hour to be found.

## 4. Consequences

- A boot while the gateway is down knows only the connected people's logins until the gateway answers; assignee
  candidates and the roster file show the others without a login meanwhile.
- A person connected with an account different from the registry's (a 409 at the gateway) is known here by
  the account they connected with.
- The member sync no longer logs login changes; the gateway's journal records them.
