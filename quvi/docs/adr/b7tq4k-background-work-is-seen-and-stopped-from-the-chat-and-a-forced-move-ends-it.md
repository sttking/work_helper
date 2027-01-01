# b7tq4k. Background work is seen task by task and stopped from the chat, and an admin's forced move ends it — Decision Record

> Date: 2026-10-24
> Affects: `../spec/console_chat.md` (I40, I51, §5) · `../spec/conversation_model.md` (I17a) · `sandbox/agent-session/{session-core,task-output,daemon,attach}.mjs` · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/webchat/ChatContextService.ts` · `server/src/controllers/{web-chat,claude-auth-admin}.controller.ts` · `web/src/chat/{BackgroundPanel,WorkPanel,composer,App,api}.tsx` · `web/src/islands/claude-auth.tsx` · ADR [qp0182](qp0182-background-work-outlives-the-turn.md), [qxqxj4](qxqxj4-the-status-line-shows-background-work-by-kind.md)

## 0. Summary / TL;DR

After [qp0182](qp0182-background-work-outlives-the-turn.md), background work keeps a conversation on its sandbox and its
Claude slot until the work ends. Nothing could end it: the turn's 중지 reaches only a running turn, and the account
screen skips a session with background work. A session whose slot hit its limit stayed stuck there. Now:

- **The session keeps each task.** Besides the counts by kind ([qxqxj4](qxqxj4-the-status-line-shows-background-work-by-kind.md)),
  it keeps what the SDK's task lines say of each live task — what it is, its subagent or workflow, its prompt, its run
  time, tokens, tool calls, last tool and summary — and says them in `status`.
- **The chat shows them.** The status line's 백그라운드 chip opens the right panel's 백그라운드 tab: a card per task.
  An agent card opens onto its prompt, a shell card onto its last output lines.
- **The chat stops them.** Each card has 멈추기, and the tab has 모두 멈추기 when two or more run. Each asks first and
  says what is lost. The session stops a task with the SDK's per-task stop, and goes on as it would after any task's end.
- **The admin can force a move.** On the account screen, "작업이 있어도 옮기기" moves a session that has background
  work, a held turn, or a sandbox that does not answer. It removes that session's sandbox at once, which ends the work.
  A session with a running turn is still skipped.
- **An older sandbox image is named, not hidden.** A session still on an image from before this cannot say its tasks
  or stop one. The tab says how many it has and that they cannot be stopped from here.

## 1. Context

- **Raised in conversation (2026-10-24).** The account screen answered a move with "❌ develop 로 옮긴 세션이 없어요.
  건너뜀: 대화 중이라 2개". The sessions had background work on an account at its limit. The person could stop a turn
  with the stop button, but not the background work, so the sessions could not be recovered.
- **Why the move skips them.** The account is the slot's directory mounted into the sandbox when it is created, so a
  move replaces the sandbox, and that ends the work in it (qp0182 §1). While work runs, a message keeps the session's
  slot even when that slot is limited (qp0182 (7), §4 "A limited slot can stall a message").
- **What the SDK gives (0.3.284, read from its types and the bundled CLI, 2026-10-24).**
  - `stopTask(taskId)` stops one task. A `task_notification` with status `stopped` follows.
  - `task_started` (description, prompt, subagent type, workflow name, spawn depth), `task_progress` (tokens, tool
    calls, run time, last tool, a one-line summary), `task_updated` (status, description) and `task_notification` (the
    end). `background_tasks_changed` lists the live tasks, as before.
  - The per-task summary for an agent comes only with the `agentProgressSummaries` option, which is not turned on here.
  - `perTaskStopAffordance` declares that the host draws per-task stops. Declared, the turn's interrupt spares
    background work. Without it, an interrupt during a turn ends background work too.
  - The CLI writes a background task's output to `<tmp root>/…/<session>/tasks/<task id>.output`. The SDK names that
    file only when the task ends.
- **The session core is in the sandbox image.** A sandbox already running when this deploys keeps the older core
  until it is replaced, and qp0182 (7) keeps a sandbox while its work runs. So work that was already running can be
  neither described nor stopped by this change.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What the session keeps of a task | Its id and kind, plus what `task_started`, `task_progress` and `task_updated` said. A task leaves when the level signal drops it or its `task_notification` comes. All of it is cleared when the session (re)opens or ends. The prompt is cut at 2,000 characters | SDK types (§1); 2,000 arbitrary | The panel shows what the SDK says, nothing the app infers |
| (2) Where the panel reads it | `status`, the same read the status line already makes (qxqxj4 (5)). Its tasks are absent from an older image | — | One read; an absent list tells an older image from one with none running |
| (3) Where it shows | A 백그라운드 tab in the right panel, present while work runs or while it is the tab open. The status line's chip opens it | decided 2026-10-24 | Beside the work log and results it belongs with |
| (4) When it is read | When the tab opens, on its ↻, and after a stop, besides the status line's own refreshes. Run times tick on the screen between reads. No polling | — | A polling period would be a number nobody decided |
| (5) Stopping one | 멈추기 asks first and says what is lost by kind (a shell's output so far stays; an agent's files stay, its final report does not come). The session stops only a task it counts as live background work | decided 2026-10-24 | The id comes from the browser |
| (6) Stopping all | 모두 멈추기 in the tab, when two or more run, after a confirm. Not on the account screen | decided 2026-10-24 ("Panel only") | — |
| (7) The turn's 중지 | Unchanged: the session does not declare `perTaskStopAffordance`, so stopping a turn still ends its background work | decided 2026-10-24 ("Don't declare") | Keeps today's behaviour; per-task stop is added beside it |
| (8) Ended tasks | Not kept. A stopped task leaves the tab; the turn the session starts after it (qp0182) is the record | decided 2026-10-24 ("None") | No store, no migration |
| (9) A shell task's output | The last 40 lines, at most 16 KB from the end, read when its card opens and on its ↻. The file is found by the task id under the tmp roots, at most five levels down and 2,000 directories | path read from the bundled CLI (§1); numbers arbitrary | The SDK names the file only at the end |
| (10) An older image | The tab says "이전 버전에서 시작한 작업 N개 — 세부 정보가 없고, 여기서 멈출 수 없어요", with no stop | decided 2026-10-24 | An empty list would read as "nothing runs" |
| (11) The forced move | On the account screen, a "작업이 있어도 옮기기" checkbox beside the move, with a confirm. It moves a session that reports background work or a held turn, or whose running sandbox does not answer, and removes that sandbox at once. It still skips one whose turn runs (this app slot streams or prepares it, or the session says running or asking). The answer counts how many moved by ending their work | decided 2026-10-24 | The escape for work that cannot be stopped from the chat — a session on an older image, or a sandbox that does not answer |

## 3. Alternatives

- **Change the account in place, as `/login` does.** Every sandbox would mount every account and pick one per turn.
  That breaks the one-account mount (ADR qp0051): any sandbox could read every account's login. And an account's login is
  shared by every session on it, so a `/login` inside one sandbox would move them all.
- **Queue a move and apply it when the session goes idle.** It does not unstick a session whose work never ends.
- **Declare `perTaskStopAffordance`.** The turn's 중지 would spare background work, leaving the panel the only way to
  stop it. Offered; today's behaviour was kept.
- **Keep ended tasks (in memory, or stored).** Offered with five per conversation. Not kept: the turn after a task's end
  already says what it did.
- **Stop all from the account screen too.** Offered. The forced move covers the admin's case.
- **Poll the session while the tab is open.** It needs a period. The tab reads on open, on ↻ and after a stop instead.

## 4. Consequences

- **Work that was already running when this deploys** shows as a count and cannot be stopped from the chat. Its
  sessions change to the new image at the turn after that work ends. The forced move is the way out before that.
- **A forced move ends a held turn** with the work. Its lines are lost from the screen.
- **A forced move does not see a turn another app slot streams** during a blue-green switch. It sees the session's own
  state, which says running for such a turn, but not a turn being prepared on the other slot.
- **The agent's summary line stays empty** until `agentProgressSummaries` is turned on, which costs model tokens.
  An MCP task's status line comes without it.
- **The output file's place is the CLI's.** It was read from the bundled CLI, not from a typed field. If a later CLI
  moves it, the card says it found no output file, and the stop still works.
- **Whether the session starts a turn of its own after a stopped task was not measured.** qp0182 measured it for a task
  that completed. The SDK sends `task_notification` with `stopped` either way.
- **A status read carries the tasks.** A few hundred bytes to a few KB more per read, the prompt being the largest.
