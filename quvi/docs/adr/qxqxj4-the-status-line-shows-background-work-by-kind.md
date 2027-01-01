# qxqxj4. The status line shows the background work running now, by kind — named from the SDK's own task type, anything unnamed as 기타 — Decision Record

> Partly superseded 2026-10-18 by [v6kq2p](v6kq2p-the-chat-is-three-panes-what-waits-first-the-work-beside-the-answer.md): the line under the composer is chips in the composer's tool row; the background work is one chip, by kind as here.

> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I40) · `sandbox/agent-session/session-core.mjs` · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/webchat/ChatContextService.ts` · `web/src/chat/{composer,App}.tsx` · ADR [qp0182](qp0182-background-work-outlives-the-turn.md)

## 0. Summary / TL;DR

After [qp0182](qp0182-background-work-outlives-the-turn.md) the session knows what background work it has running.
Nothing on the screen showed it: a person could not tell whether work was still going or had ended. Now:

- The session counts its live background work by the SDK's `task_type`, and reports that with the count it already
  reported (`level`, `status`).
- The status line asks the running session for it when it refreshes. It shows one item, "백그라운드", with the counts by
  kind on the bar: "셸 1 · 에이전트 2".
- The screen names the kinds it knows. A kind it does not know shows as "기타", so the counts always add up to the total
  even after the SDK adds a kind.
- The line also refreshes when an answer lands in the conversation. A turn the session starts on its own does not
  turn the screen's "working" state on, so a turn's end alone would miss it.

## 1. Context

- **Raised in conversation (2026-09-30).** The person found it inconvenient that background work did not show in the
  status line. They asked whether it could show by kind, given that Claude Code changes.
- **What the SDK gives (0.3.284, read from its types and the bundled CLI 2.1.284, 2026-09-30).**
  - `background_tasks_changed` gives each task a `task_type` and a `description`.
  - `task_type` is typed as a plain string, not an enum. The CLI fills it with its internal task type: `local_bash`,
    `local_agent`, `local_workflow`, `monitor_mcp`, `monitor_ws`, `mcp_task`, `remote_agent`, `in_process_teammate`,
    `dream`, `auto_mode_scan`.
  - The SDK's own friendly labels ("shell", "subagent", "monitor", …, raw type for unknown ones) reach only the Stop hook
    input, not the level signal.
  - **A `Monitor` on a shell command is a `local_bash` task.** It is marked as a monitor only in a field the level
    signal does not carry, so it counts as 셸. A WebSocket monitor is `monitor_ws`.
- **Not in this signal:** session crons (`CronCreate`, `ScheduleWakeup`) and cloud routines. They are not tasks of the
  CLI process.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) How it shows | One item "백그라운드" with the counts by kind on the bar ("셸 1 · 에이전트 2"); absent when none runs | decided 2026-09-30 ("바에 종류별로 바로") | Offered with "the total, kinds in the tooltip" and "the total alone" |
| (2) Who names a kind | The session reports the SDK's raw `task_type`; the screen maps it to a word | — | The words are the screen's; a new word needs no new sandbox image |
| (3) The kinds named | 셸 (`local_bash`), 에이전트 (`local_agent`), 워크플로 (`local_workflow`), 모니터 (`monitor_mcp`, `monitor_ws`), MCP 작업 (`mcp_task`); any other as 기타 | arbitrary (the kinds a conversation sandbox can start) | A kind the SDK adds later still counts, as 기타, instead of vanishing |
| (4) An older sandbox image | It reports the count without kinds: the item shows the bare count | — | Until its container is replaced at its next turn, as in qp0182 §4 |
| (5) Where the line gets it | Asked of the running session (`status`) on each status line read; nothing is stored | — | The level is the session's own and is only true now; a stored copy would go stale between turns |
| (6) When the line refreshes | As before, plus when the last answer in the conversation changes to a finished one | — | The turn a finished task starts (qp0182) does not set the screen's working state |

## 3. Alternatives

- **The total on the bar, kinds in the tooltip.** Offered first as the shorter bar. The kinds on the bar were chosen.
- **The total alone.** Offered. It does not tell a waiting shell from three agents.
- **Name the kinds from the SDK's own labels** (the Stop hook's `background_tasks`). It is sent only when a turn stops,
  not on every change. Its words are English, and the screen would map them anyway.
- **Store the level on the session at each turn's end** (a column). A migration, and it would still be stale after the
  work ends until the next read.
- **Push each change to the screen.** The session would send every `background_tasks_changed` to a watch, and the app would
  signal the console stream. That needs more moving parts than a read at the moments the line already refreshes.

## 4. Consequences

- **A status line read costs one `docker exec`** when the conversation's sandbox is running, as a turn's start does
  (qp0182 §4).
- **The count is as of the last refresh.** Work that ends without the session starting a turn after it does not update
  the line until the next refresh. The SDK starts a turn after every background task ends (qp0182 §1, measured), so this
  should be rare.
- **A shell-command `Monitor` shows as 셸** (§1).
- **Crons and cloud routines do not show.**
