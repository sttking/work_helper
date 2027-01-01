# qp0185. The preview attaches with its repository — a conversation carries the preview tool only when it picked the repository the preview runs — Decision Record

> Partly superseded (2026-10-06): the preview's repository is one of the preview's repositories — quvi or a plain stack (homepage).

> ⚠️ **Partially superseded by ADR [ep1qb9](ep1qb9-the-preview-serves-plain-stacks-only-quvi-is-tried-on-its-staging-server.md)** (2026-11-27): (1) — the preview's repositories are the plain stacks only (today homepage); picking quvi no longer brings the tool. (2) and (3) still hold.

> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I45) · `../spec/claude_agent_harness.md` (I19) · `server/src/modules/webchat/chat-setup.ts` · `server/src/modules/preview/PreviewTurnService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `web/src/chat/setup.tsx`

## 0. Summary / TL;DR

A conversation with a setup carries the preview tool (`preview_start`, `preview_status`, `preview_logs`, `preview_stop`)
only when its picked repositories include the one the preview runs (the gateway's deploy project, quvi). Fleet still
attaches regardless, and a session without a setup still carries everything.

## 1. Context

- ADR qp0162 (3) attached preview and fleet to every conversation. The preview runs only a pushed branch of one repository,
  so in a conversation about another repository (q-play, 2026-09-30) it is a tool with nothing to run — and its line in
  the system prompt tells the model to start a preview after a change, which there points at the wrong thing.
- The preview is not in the MCP picker, so a person could not see that it was attached.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) When | A setup whose repositories include the preview's repository (compared by name, owner dropped, any case) | decided 2026-09-30 | "작업 리포가 quvi 일 때만 붙이기" |
| (2) Without a setup | As before — attached | — | ADR qp0162 (8) |
| (3) Fleet | Unchanged — attached regardless | — | Not part of the ask |

This partly supersedes [qp0162](qp0162-a-conversation-picks-what-it-works-with.md) §2 (3) (preview attaches regardless).

## 3. Alternatives

- **The preview as a pick in the MCP list.** Offered; the repository was chosen.

## 4. Consequences

- A conversation that clones quvi without picking it does not have the preview; picking quvi in the status line brings it
  from the next turn (ADR qp0162 (7)).
