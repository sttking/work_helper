# mgbk7q. Agent Merge 차단 is a setup switch, and the GitHub relay enforces it — Decision Record

> Partly superseded 2026-11-06: §4's "settings stay open" — changing the default branch, renaming a branch and GraphQL `updateRepository` are refused too. The rest stands.

> Date: 2026-11-06
> Affects: `../spec/github_pr.md` (I18, I18a) · `../spec/console_chat.md` (I45b) · `contracts/src/chat.ts` (`ChatSetup.agentMergeBlocked`) · `server/src/modules/github/{GithubRelayService,GithubRelayTurnService,RelayMergeGuard,ReceivePackCommands}.ts` · `server/src/modules/webchat/{chat-setup,ChatSetupService}.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `web/src/chat/setup.tsx`

## 0. Summary / TL;DR

A conversation's setup gets one more switch, **Agent Merge 차단**, off unless turned on. With it on, the GitHub relay
refuses that conversation's pull request merges and its writes to a repository's default branch, before anything
reaches GitHub, and tells the agent why. Opening branches and pull requests, commenting and every other write pass as
GitHub allows. A conversation that does not turn it on is relayed exactly as before.

## 1. Context

- The scheduled security watch (control-plane#137) runs as a triggered q-play conversation under the CTO's account and
  proposes fixes as pull requests that a person reviews and merges. A run holds its owner's GitHub token
  (`triggered_conversations.md` I2), and control-plane is a private repository on the Free plan, which offers no branch
  protection, so nothing on GitHub stops that token from merging or pushing `main`.
- Telling the model "do not merge" is not a boundary (`triggered_conversations.md` §5 says the same of "read only").
- A separate machine account with the read role, pushing from its own fork, was proposed (PR #158).
  That needs organisation-wide private forking, an outside collaborator, a q-play credential change, and five platform
  questions it lists as unsettled.
- Every conversation's `gh` and `git` already go through the relay, which holds the person's token on the
  server; the sandbox holds only a turn token. The relay already reads a push's command list, and #1515 asks
  it to refuse pushes to a closed PR's branch with a reason.
- HJ (2026-11-06): a checkbox in the conversation's setup; when checked the relay blocks merges, otherwise it does not.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| Where it is chosen | The conversation's setup (`agentMergeBlocked`), beside auto memory; a preset and a trigger carry it like any pick | decided 2026-11-06 (HJ) | An unattended conversation needs it; a person's own conversation keeps merging when asked |
| Default | Off; a session without a setup is off | decided 2026-11-06 (HJ) | Nothing changes for a conversation that does not choose it |
| Where it is enforced | The GitHub relay, before the request goes upstream | decided 2026-11-06 | The one path every request takes, on the server, out of the model's reach |
| When a change applies | Pinned to the turn token at the turn's start; a change applies from the next turn | decided 2026-11-06 | As every setup change (ADR qp0162 (7)); the relay reads no database per request |
| What is refused | A PR merge (REST `PUT …/pulls/{n}/merge`; GraphQL `mergePullRequest`, `enablePullRequestAutoMerge`, `enqueuePullRequest`), the merge API (`POST …/merges`, GraphQL `mergeBranch`), and writes to the default branch: a push that creates, moves or deletes it, a ref `PATCH`/`DELETE` of it, a contents `PUT`/`DELETE` on it or naming no branch, `merge-upstream` into it. GraphQL `updateRef`, `updateRefs` and `createCommitOnBranch` are refused on any branch | decided 2026-11-06 | "Merge" without the default branch would leave `git push origin main` open on an unprotected repository. The three GraphQL ref writes are refused outright because judging their target would need ref ids resolved; `gh` does not use them |
| Repositories by id | `repositories/{id}/…` is judged like `repos/{owner}/{name}/…` | measured (GitHub REST accepts both) | Otherwise the id form would go around it |
| Doubt | Refuses: an undecodable path, a compressed or non-JSON body, a push whose command list is not read to its flush, a default branch GitHub will not name | decided 2026-11-06 | The conversation is the one being held, so the relay never guesses in its favour |
| The default branch | Asked of GitHub as the person, per request that needs it | decided 2026-11-06 | No cache to go stale; only blocked conversations' writes ask |
| The reply | 403, the reason in the message (JSON `message` for `gh`, plain text for `git`), and the system prompt tells the agent the switch is on | decided 2026-11-06 | The agent learns why and opens a PR instead |
| What passes | Upstream byte for byte; a push's read prefix is replayed ahead of the rest, and the push is still noted (`github_pr.md` I18) | decided 2026-11-06 | The relay does not change what it forwards |

## 3. Alternatives

- **A machine account pushing from its own fork** (PR #158). GitHub would enforce it, but it needs
  organisation-wide private forking, an outside collaborator, a token that reaches both the fork and the repository, and
  settles none of its five open questions. The relay already sits on every request.
- **"Do not merge" as an instruction.** Not a boundary.
- **Branch protection or rulesets.** Not offered for private repositories on the Free plan; an admin token could change
  them anyway, and they would bind the person's own merges too.
- **An allow-list for blocked conversations** (only reads, PRs and comments pass). Tighter, but every `gh` command not
  on the list breaks, and the request was to block merges, not to narrow GitHub. Kept in mind if a merge path is found
  outside the list above.
- **Blocking merges for every conversation.** People merge from their own conversations when they ask to.

## 4. Consequences

- A blocked conversation's writes that need the default branch's name wait one GitHub call; reads and other writes are
  not delayed. A request body that is judged (GraphQL, a contents write, `merge-upstream`) is read whole before it is
  sent, so a large contents write is held in memory once.
- Other writes stay open in a blocked conversation: settings, workflow dispatch, releases, other branches, and the
  `release/*` lines. Agent Merge 차단 is about merges and the default branch, not a read-only mode.
- A merge path GitHub adds later is not refused until it is added here.
- A conversation with the switch off is unchanged, and so is #1515's question (a closed PR's branch), which can reuse
  the refusal shape.
- Not verified against GitHub itself: the refusals are tested with GitHub stubbed, and no blocked conversation has run.
