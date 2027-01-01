# k7m2rp. The last turn's MCP report is kept with the conversation, not in the slot's memory — Decision Record

> Date: 2026-10-09
> Affects: `../spec/console_chat.md` (I40) · `server/src/db/schema/chat_session.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/webchat/ChatContextService.ts`

## 0. Summary / TL;DR

At a turn's end the conversation's session says which slash commands its MCP servers give and how each server stood.
The app kept both in the memory of the slot that ran the turn, so every deploy emptied the `/` menu's MCP commands and
the status line's server states until a turn ended on the new slot, and a turn handed over by a deploy's drain never
stored them at all. Now the last report is kept on the conversation's session row, written by whichever slot saw the
turn end, and any slot answers from it.

## 1. Context

- console_chat I40 said the commands and states are "known … only on the slot that ran it (memory)". On 2026-10-09
  seventeen deploys between 16:15 and 23:11 KST left a conversation with 큐비봇 attached answering `mcpCommands: null`
  minutes after the last one, though turns had run in it that evening (#1202).
- A turn handed over by a drain (ADR v7k2qd), or whose stream was lost, ends on the new slot's watch. That path recorded
  the context usage on the session but not the MCP report, so the turn most likely to be running during a deploy did
  not refill the lists either.
- The app cannot rebuild them: the servers run in the conversation's sandbox with that turn's credentials, and nothing
  asks a server for its prompts outside a turn.
- The session row already holds what a turn's end reports for the status line: the context usage, and the skills the
  last turn placed from repositories (ADR qp0180).

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| (1) Where | Two columns on the conversation's session row, beside the context usage and the placed skills: the commands and the server states as the last turn reported them | decided 2026-10-09 (#1202) |
| (2) Who writes | Whichever slot saw the turn end: the one that ran it, or the one whose watch finished a turn handed to it | follows from (1) |
| (3) A turn that did not report one of them | Leaves it as it was (an older sandbox image, or a segment cut before its end) | follows from (1) |
| (4) A turn that reported an empty list | Empties it — the servers said there are none | follows from (1) |
| (5) What is kept | Only what the turn said: each command's name, description and argument hint; each server's name and status. The connections themselves stay in the sandbox | follows from (1) |

## 3. Alternatives

- **Keep the memory, and only add the watch path's write.** Not chosen: the first `/` after every deploy would still be
  empty until a turn ended on the new slot.
- **A table of its own.** Not chosen: one small report per conversation, written once per turn, is the same kind of
  data the session row already carries.

## 4. Consequences

- After a deploy, a conversation offers its MCP commands and shows its servers' last state without a new turn.
- A conversation from before this change has neither until its next turn ends, as before.
- A server taken out of a conversation's setup keeps its commands in the list until the next turn reports, as before.
