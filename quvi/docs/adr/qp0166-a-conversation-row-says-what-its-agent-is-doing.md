# qp0166. A conversation's row says what its agent is doing, and background work is a conversation — Decision Record

> Partly superseded 2026-11-13 by [h8ct2w](h8ct2w-the-gateway-does-not-read-ci-no-merge-gate-on-checks-no-ci-auto-fix.md): §2 (6) — no CI fix conversation is opened any more; one already in a list keeps its label.

> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I7, I46, the thread list and `/since` contracts) · `contracts/src/chat.ts` (`ThreadState`, `Since.states`) · `server/src/db/schema/web_chat_thread_activity.ts` + `server/drizzle/0006_web_chat_thread_activity.sql` · `server/src/modules/webchat/{ThreadActivityService,WebChatService,ThreadLabels}.ts` · `server/src/db/repositories/{WebChatThreadActivityRepository,ChatSessionRepository}.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/pr/PrEditService.ts` · `server/src/modules/gateway/GatewayCiFixService.ts` · `web/src/chat/{threads,realtime,App}.ts(x)` · `web/src/chat/chat.css` · ADR [qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md), [qp0161](qp0161-the-chat-is-conversations-notices-go-to-the-notifications-screen.md)
> Partly superseded 2026-10-03 by [ra4w2k](ra4w2k-a-conversation-row-spins-while-its-background-work-runs.md): §2 (1), (4) — a row also spins, as the new state `background`, while background work a turn left runs in its session, and as `running` while the turn the session starts on its own runs; the composer's [중지] stays on `running`. The rest stands.
> Partly superseded 2026-11-13: §2 (6) — the 알림 screen no longer gets the CI fix's result line; it stays in the attempt's conversation only.

## 0. Summary / TL;DR

A coding-agent chat has three states a person needs to tell apart: the agent is **working**, it is **waiting on the
person** (a question), or it is **done** (an answer not yet read).

- The chat list shows a **spinner** on a row while a turn works in it.
- It shows the **blue dot** while the agent asks a question, and, as before, for an unread answer.
- Background agent work that nobody asked for in a conversation (a CI fix) reports into **a conversation of its
  own**. The 알림 screen gets only how it ended.

## 1. Context

- **Working, asking and done looked the same** (2026-09-30, in chat). A row had one mark, the unread dot. A turn
  still working and one that had finished both showed it once something new was stored. A question asked showed it
  only until read.
- **A CI fix's tool lines stood among the 알림 screen's notices.** The CI fix sent its progress with no thread. Since
  ADR qp0161, a thread-less bot message is a notice, so every attempt put a list of `✅ Bash: …` lines on the 알림 screen.
  Nobody reads those there, and the attempt's result was never reported at all. The conflict fix already had a thread
  of its own (`gw-conflict-<id>`).
- **The server already knows both states, but not in one place.** A running turn is known to the slot running it
  (in memory, `OrchestratorTurnService.running`; ADR qp0154 lets the other slot pick up the next segment). A question
  waiting is in the database (`chat_session.pending_ask`). The chat list is served by either slot.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) States | `running`, `asking`, or none; `asking` wins | decided 2026-09-30 | The three states of a coding agent: working, waiting on the person, done. Done is the unread mark as before |
| (2) Marks | running: a turning spinner in the dot's place. asking: the blue dot and a bold title, even once read. Unread answer: the blue dot | decided 2026-09-30 ("asking can be blue too") | Waiting on the person and done both call the person; working does not |
| (3) Where running lives | A row per person × thread in `web_chat_thread_activity`, beaten every 30 s by the slot running the turn and removed when it ends. A beat older than 90 s is not running | decided 2026-09-30 (the table) · arbitrary (30 s, 90 s) | Either slot can list it. A slot that dies mid-turn leaves a row that goes stale by itself, so nothing needs to clean up after a crash |
| (4) Which turns | A conversation's own turn (`OrchestratorTurnService`), and an edit turn that reports into a thread (`PrEditService.editTurn` with a thread: CI fix, conflict fix) | decided 2026-09-30 | Both are an agent working where the person can open it |
| (5) Delivery | `GET /webchat/threads` rows carry `state`; `GET /webchat/since` carries `states` (every thread with one). A change is a `chat` console signal, so an open chat on either slot reads `/since` at once; the 20 s poll corrects a missed one | decided 2026-09-30 | No new stream event. The signal already crosses slots (ADR qp0152) |
| (6) Background work | A CI fix attempt is the conversation `gw-ci-<cycle id>` ("CI 수정 #N"): its progress and its last line there. The 알림 screen gets one line on how it ended (fixed and pushed / nothing to fix / failed), with a link to the conversation | decided 2026-09-30 | The person asked for "the chat shows the work; the 알림 screen only the result". Before, the result was reported nowhere |

## 3. Alternatives

- **Keep running in each slot's memory and ask both.** The list would need a call across slots per read, and a
  deploy would lose it.
- **Infer running from the last message (a progress message not yet replaced by an answer).** A turn that died
  leaves its progress message behind, and the spinner would turn forever.
- **A separate mark for asking (another colour or an icon).** The same blue as an unread answer was chosen:
  both wait on the person.
- **Leave the CI fix's progress out and report only the result.** Seeing the work in the chat was chosen.

## 4. Consequences

- **A new table** (expand-only migration). Rows exist only while turns run.
- **The beat comes from a timer on the slot, not from the turn's output.** A turn that thinks quietly for minutes keeps
  its spinner; only a slot that stops (it died or was killed) loses it.
- **`asking` is only for conversation sessions** (`THREAD`). A PR session's questions do not mark a row.
- **Each state change makes every open chat read `/since` once.**
