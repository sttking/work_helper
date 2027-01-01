# k4r8tz. While a turn runs, each agent it started has a card — where it stands taken from the SDK's own task lines, and an Agent call reads as an agent — Decision Record

> Date: 2026-10-12
> Affects: `../spec/console_chat.md` (I30a) · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` (`TurnProgress`) · `server/src/dto/chat/MarkdownView.ts` · `contracts/src/chat.ts` (`Step`, `AgentTask`) · `web/src/chat/views.tsx` · `web/src/chat/views.css` · ADR [qp0184](qp0184-a-turn-reads-in-the-order-claude-worked.md) §2 (3)

## 0. Summary / TL;DR

While a conversation turn works, a band between its steps and the draft answer shows **one card per agent the turn
started**: what it was asked to do, where it stands (실행 중 · 끝남 · 실패 · 멈춤, and 백그라운드 when it runs on its
own), the call it is on or made last, how many calls it made, and how long it ran **as the SDK measured it**. Cards
sit side by side, so parallel agents do not interleave. When the turn ends the band goes; the steps keep each Agent
call, which now reads as an agent (a mark, its task in plain words) rather than as a monospaced tool line.

Where an agent stands comes from the SDK's task lines (`task_started`, `task_progress`, `task_updated`,
`task_notification`), joined to the Agent call by `tool_use_id`. Only state, the background mark, the duration, the
call count and the last tool's name are kept — never what the task lines carry of its summary, prompt, output or final
report.

Apart from the task lines, an Agent line opens onto the agent's final report once a foreground agent has ended well: its
call's own result, cut as any call's, without the SDK's frame (10). A background agent's report is not in the chat, and
its line says so.

## 1. Context

- #1182 (2026-10-09): with several background agents a person could not tell how many run, what each was asked, which
  tool each is on, or how long each has gone. A sub-agent's calls hung folded under its Agent call (qp0184 (3)), the
  latest in 11.5px.
- **The call does not say where a background agent stands.** An Agent call that runs in the background returns at once
  (its result is a "launched" placeholder): its line turns 끝남 while the agent works on. The steps alone cannot
  draw a background agent's state truthfully.
- **The SDK says it (0.3.284, read from its types on 2026-10-12).** Each task a tool call starts is reported by
  `task_started` (with `tool_use_id`, `is_backgrounded`), `task_progress` (`usage.duration_ms`, `usage.tool_uses`,
  `last_tool_name`, and a model-written `summary`), `task_updated` (a patch naming only the `task_id`: `status`,
  `is_backgrounded`) and `task_notification` (`status` completed · failed · stopped, `usage`, a `summary`, an
  `output_file`). The sandbox session already forwards every line of a turn ([qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md));
  the parser dropped them.
- qp0184 (3) rejected showing a sub-agent's words and calls **inline**, because parallel sub-agents interleave line by
  line. A card per agent does not interleave.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The band | While the turn works, between its steps and the draft answer: one card per Agent call of the main agent, in the order they were started; gone when the turn ends (answered, failed or cancelled) | decided 2026-10-12 (#1182 directions 1 and 2) | Claude Code's background-agent panes |
| (2) A card | Its task (the call's `description`; "설명 없음" when absent — never the head of its prompt, which the history's target line falls back to), where it stands, the call it is on (else its last; else the SDK's last tool name; else "아직 도구 호출 없음"), its call count (the larger of the calls the chat saw and the SDK's count — some may not reach the chat), its duration | decided 2026-10-12 | The issue's four questions: how many, what for, on what, how long |
| (3) Where it stands | The SDK's task state when it reported one; else the call's own state. A foreground agent whose call has returned is taken as its call says, even if the last task line said it runs. Once the SDK said a task ended, a later "running" line is dropped whole and does not revive it. The duration and the call count only grow, so a line that arrives after a newer one does not take them back. The SDK documents no order between its level signal and its task lines; the order among task lines is not documented either, so none is assumed | — | A background agent's call says nothing of it, a foreground agent's call returns when it ends; nothing is guessed |
| (4) The duration | The SDK's `usage.duration_ms` as of its latest line, never a clock on the screen | decided 2026-10-12 | The server's and the browser's clocks differ, and a reloaded screen has no start to count from |
| (5) What is kept of a task | State, background mark, duration, call count, last tool name — on the Agent step's `task`, in the message only | decided 2026-10-12 | `summary`, `prompt` and `output_file` are the sub-agent's words or report, which qp0184 (3) still keeps out |
| (6) The turn history | `workflow.tool_calls` unchanged; the parent links and the order of calls as before | decided 2026-10-12 | The history is not the screen's |
| (7) The Agent line among the steps | A mark "에이전트", its task in plain text, 백그라운드 when so, the SDK's duration once ended; its state as in (3). After the turn ends, a task last reported running is drawn with a neutral mark ("상태 모름") and "턴이 끝날 때 실행 중이었어요" | — | The chat is no longer told once the turn ends ([qp0182](qp0182-background-work-outlives-the-turn.md)): a spinner it can never settle, or the "launched" call's tick, would both be false |
| (8) Updates | The progress message is rewritten when a task's state, background mark, call count or last tool changes. A running task's duration alone does not rewrite it and rides on the next rewrite. An ended task's duration does: the SDK reports the end (`task_updated`) before the line with the final duration (`task_notification`), so that line rewrites the message once; a repeat of the same value does not | observed 2026-10-12 with SDK 0.3.284 (CLI 2.1.284): in every run `task_updated` came first, and an ended agent's card showed its last progress duration until an unrelated rewrite | `task_progress` can come often, and each rewrite stores the message. The final duration is one write per agent, and nothing else may come before the turn ends |
| (9) Other tasks | Only an Agent call carries `task`; an ambient task, a background shell, or a task with no tool call are left out | — | The band is about agents (#1182) |
| (10) An agent's final report | The Agent line opens as any call's ([qp0169](qp0169-the-chat-unfolds-what-a-tool-did.md)): its prompt, then its result. Once a foreground agent has ended well (its task line says completed, or its call has returned while its last task line still says running — a foreground agent's call returns when it ends, (3); and its call did not fail) the result is its final report and is shown under "최종 보고". That result is the SDK's own for the call (`tool_use_result.content`: the report alone) rather than the tool_result's text, which wraps the report in the harness's frame (a note, the report indented, the agent's id and usage) — taken only when the line carries that one result, the call did not fail, and the SDK says it completed with text; otherwise the tool_result as before. The same cut (20 lines · 2,000 characters), the same place (the message), plain text. A background agent's result is its launch placeholder, kept as before and never shown as its report: the line says the chat keeps none. With no task line, nothing tells the two apart, and the result is shown as any call's, not named a report | decided 2026-10-14; the frame and the background lines measured 2026-10-14 with SDK 0.3.284 (CLI 2.1.284), a local run on synthetic files | The frame took about 470 characters and five lines of the cut. A background agent's report reaches the stream only as `task_notification.summary` and the sub-agent's last words — after the turn when it outlives it, not at all when the session's process ends first — which (5) and qp0184 (3) keep out; its output file is the sub-agent's whole transcript, inside the sandbox |

## 3. Alternatives

- **Derive the state from the steps alone.** No server change, but a background agent reads 끝남 the moment it starts.
  Rejected: it fabricates a state.
- **Count the time on the screen from when the card first appeared.** Shows a ticking clock, but starts over on every
  reload and is not what the agent ran. Rejected for (4).
- **Stamp the server's clock on each task and count on the screen from it.** Ticks, but the browser's and the server's
  clocks are not the same clock.
- **Show the head of the prompt when an Agent call has no description**, as the history's target line does. It is
  the instructions given to the sub-agent, not a title, and shown in bold as the agent's task it reads as one.
- **Show the SDK's progress `summary` on the card.** It is a model-written line of the sub-agent's — its words, which
  this decision does not open. Left for #1182 direction 3.
- **Keep the task in `workflow.tool_calls`.** A schema-shaped change for something only the screen reads.
- **Keep a background agent's report from `task_notification.summary`, or read its output file when opened** (for
  (10)). The summary held the whole report in the 2026-10-14 runs, but keeping it is (5)'s question and widens what the
  message stores; the output file is the sub-agent's transcript, every tool result in it, read from inside the sandbox.
  Neither was taken.

## 4. Consequences

- A turn with agents rewrites its message somewhat more often (a task's start, end and each new sub-agent call count).
- While an agent runs, its duration is the one the SDK last reported, so it can lag between reports; it is labelled as
  the SDK's on hover.
- An agent still running when the turn ends is not followed further in the chat: its card goes with the band, and its
  line says it was still running. Its work outlives the turn as [qp0182](qp0182-background-work-outlives-the-turn.md) says. The status line still counts it ([qxqxj4](qxqxj4-the-status-line-shows-background-work-by-kind.md)).
- A sandbox image whose SDK sends no task lines draws the cards from the calls alone; a background agent then reads as
  its call does.
- A message from before this change has no `task` on its Agent steps and draws as it did, with the new Agent line.
- (10): a foreground agent's stored result is its report without the frame, so up to 2,000 characters of the report fit
  where the frame took about 470. A message stored before keeps the framed text; it is named a report when its step
  has an ended task line. No field is added and nothing new is kept.
- (10) tells a background agent by its task line's background mark. SDK 0.3.284 set it on every agent's `task_started`
  in the 2026-10-14 runs, but the SDK's type makes it optional: an SDK that leaves it out would show a background
  agent's launch placeholder, once the agent ends within the turn, under "최종 보고".
