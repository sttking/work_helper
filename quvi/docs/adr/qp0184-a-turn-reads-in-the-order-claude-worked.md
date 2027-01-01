# qp0184. A conversation turn reads in the order claude worked — its words and tool calls interleaved — Decision Record

> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I30 · I30a) · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` (`TurnProgress`, `push`) · `server/src/dto/chat/MarkdownView.ts` · `server/src/dto/chat/ToolsView.ts` · `server/src/db/schema/workflow.ts` (`ToolCall`) · `contracts/src/chat.ts` (`Step`, `MarkdownView`) · `web/src/chat/views.tsx` · `web/src/chat/App.tsx`
> Partly superseded 2026-10-05 by [qgbhf3](qgbhf3-the-infra-reads-gain-node-telemetry-and-a-reply-naming-an-unread-machine-is-withheld.md): §2 (1) as to when a text step appears in a turn that reads the fleet — after the turn's first fleet read a step that could name a machine is held until checked, and when the answer is withheld for naming a machine the turn's fleet reads did not return, the steps that name it are not kept, those shown before the read included. A turn that reads no fleet is unchanged. The order, the tool lines and the rest stand.
> Partly superseded 2026-10-12 by [k4r8tz](k4r8tz-while-a-turn-runs-each-agent-it-started-has-a-card.md): §2 (3) as to how a sub-agent shows while the turn works — each Agent call also has a card of its own above the draft answer (its task, where it stands as the SDK reports, its current call, its call count, the SDK's duration), and an Agent call reads as an agent among the steps. Its calls still hang under the Agent call and its words are still not shown. The rest stands.

## 0. Summary / TL;DR

A conversation turn's message now carries **what claude did, in the order it did it**: the words it wrote between tool
calls, and each call on its own line — the way Claude Code shows a turn. The answer (the words after the last call)
comes last. A sub-agent's calls hang, folded, under the Agent call that started them. The "사용한 도구" fold is gone
from new turns; older messages keep drawing it.

## 1. Context

- A turn was one message: every tool call folded under "사용한 도구",
  then the answer. #844 (2026-09-30) gave the fold the same title while working and after.
- The words claude writes between calls ("먼저 목록을 볼게요") were drafted on the screen and then **thrown away**:
  a new assistant message started the draft over, and only the `result` line's text — the last message — was
  kept. So the fold could not be unfolded into an order; the material was gone.
- The session in the sandbox is the Agent SDK ([qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md)). Its
  stream already says everything: each text block and `tool_use` as an `assistant` line, each result as a `user` line,
  and a sub-agent's lines marked with `parent_tool_use_id`.
- 2026-09-30, in chat: the chat is a work tool and also where the team **sees how a current agent works**. It should
  read like Claude Code and keep what the SDK gives.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Shape | The message's markdown view carries `steps` — `{type: text}` or `{type: tool}` in arrival order — then `text` | decided 2026-09-30 | Claude Code's transcript |
| (2) The answer | The text steps after the last call are dropped from `steps`; the `result` text is the message's text | — | The stored answer stays the one authoritative text; no double |
| (3) Sub-agents | Their calls are not steps: they hang under the Agent call (`parent`), folded as "하위 에이전트 도구 N개", the latest showing while one runs; their words are not shown | — | Claude Code shows a sub-agent as one call with its progress; parallel sub-agents would otherwise interleave |
| (4) A call's result | Matched to its call by the `tool_use` id, not by name and target | — | Two identical parallel calls were confused |
| (5) Tool lines | Always shown (not folded); a press opens input and result as before ([qp0169](qp0169-the-chat-unfolds-what-a-tool-did.md)) | — | Seeing the work is the point |
| (6) Still working | The view says `working` until the answer lands; "입력 중" stays on while it does | — | Replaces the `tools` view the progress message used to be |
| (7) No tool call | No steps: the message is the answer alone, as before | — | Nothing to interleave |
| (8) Older messages | Drawn as before (fold + answer) | — | They have no order to show |

## 3. Alternatives

- **Unfold the "사용한 도구" fold by default.** Shows the calls but not the words between them, and not the order.
- **Keep the fold and add the in-between words to it.** Still two blocks; the words read as metadata, not as the turn.
- **Show a sub-agent's words and calls inline.** Parallel sub-agents interleave line by line and the main turn is lost.
- **Show thinking blocks.** Not asked for here; the stream carries them only when thinking is on. Left for later.

## 4. Consequences

- A turn's message is longer and every progress update carries the steps so far (the same per-call cut as qp0169).
- The in-between words are stored in the message, not in the turn history: `workflow.tool_calls` keeps name, target
  and state (`Workflow.answer` drops the rest), and `workflow.assistant_text` is still the answer alone.
- The progress message is a markdown view now, not a `tools` view; a screen from before this change shows its text.
- A cancelled turn keeps its steps and ends with "중단됨".
