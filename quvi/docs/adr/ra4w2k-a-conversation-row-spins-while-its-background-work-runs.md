# ra4w2k. A conversation's row spins while background work a turn left runs, and 중지 stays a turn's — Decision Record

> Date: 2026-10-03
> Affects: partly supersedes [qp0166](qp0166-a-conversation-row-says-what-its-agent-is-doing.md) (1), (4) · `../spec/console_chat.md` (I46, the thread list contract) · `contracts/src/chat.ts` (`ThreadState`) · `server/src/db/schema/web_chat_thread_activity.ts` + `server/drizzle/0039_thread_activity_kind.sql` · `server/src/db/repositories/WebChatThreadActivityRepository.ts` · `server/src/modules/webchat/ThreadActivityService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `web/src/chat/threads.ts` · ADR [qp0182](qp0182-background-work-outlives-the-turn.md), [qxqxj4](qxqxj4-the-status-line-shows-background-work-by-kind.md)

## 0. Summary / TL;DR

- A conversation's row in the chat list **spins while background work a turn left runs** in its session. It also spins
  while the turn the session starts on its own when that work ends runs.
- The row's state for that work is a new **`background`**. The list draws it as the same spinner as `running`. The
  composer's [중지] shows only for `running`, because no turn is running for it to stop.

## 1. Context

- **Raised in conversation (2026-10-03).** A turn started tests in the background and answered "the tests are running,
  I will report when they end". The row stopped spinning. The person could not tell from the list whether the
  conversation was still working or done.
- **The spinner followed one call.** `running` was held only around a conversation's own turn
  (`ThreadActivityService.during`). After [qp0182](qp0182-background-work-outlives-the-turn.md), the app watches a session
  that has background work and adopts the turn the session starts when that work ends. Neither the watch nor the adopted
  turn marked the row. Only the status line under the composer showed the work ([qxqxj4](qxqxj4-the-status-line-shows-background-work-by-kind.md)),
  and only in the open conversation.
- **The composer reads the same state.** [중지] shows while the open thread is `running`. `/webchat/stop` interrupts a
  turn. With no turn running, it answers "현재 실행 중인 작업이 없습니다" and stops nothing in the background.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What the row shows | The spinner, the same as a turn, while background work a turn left runs, and while the turn the session starts on its own runs | decided 2026-10-03 ("같은 스피너") | Offered with a mark of its own |
| (2) The state | A new `background`. The list maps it to the spinner. The composer's [중지] stays on `running` alone | decided 2026-10-03 ("턴일 때만 띄움") | [중지] for background work would stop nothing and answer that nothing runs |
| (3) Which kind the adopted turn is | `running` | — | It is a turn: `/webchat/stop` reaches it |
| (4) Where it is kept | The same row per person × thread, with a nullable `kind` (`background`, or null for a turn). An older slot during a switch writes null and reads every row as `running` | — | Either slot serves the list. Expand-only |
| (5) Who holds it | The watch of [qp0182](qp0182-background-work-outlives-the-turn.md): from its `watching` line while that line says background work or a held turn, as `background`, and from `adopted`, as a turn, on the thread the session's route names. It lets go when the watch ends. A turn that ends with work left marks it before its own hold goes | — | The watch is the one place that knows the work runs. The handover keeps the row from going bare between the two |
| (6) Several holds on one row | Counted per slot: the row goes when the last hold on that slot lets go. It says `running` while any turn holds it | — | A turn's end and the watch that follows it overlap |
| (7) A watch that ends for another slot (`replaced`, `released`, a draining slot) | Stops beating and leaves the row to go stale (90 s). It does not clear the row | — | The other slot's watch beats the same row. Clearing it would hide its spinner until that slot's next beat |

## 3. Alternatives

- **A mark of its own for background work.** Offered. The person chose the same spinner, since what a person needs from
  the list is "still working or not".
- **`running` for background work too, with no new state.** This needed no contract or screen change. But [중지] would
  show for work it cannot stop, and pressing it would answer that nothing runs. Offered, and the person chose (2).
- **Mark the row from the status line's read** (`GET /webchat/context` asks the session). That read happens only for
  the open conversation, so the rest of the list would still not spin.

## 4. Consequences

- **The spinner can outlast the work by up to a minute.** The watch learns the level when it attaches. Afterwards it
  learns only that a turn began (`adopted`) or that nothing is left (`idle`, after the session's 60 s grace,
  qp0182 (2)). The SDK starts a turn after every background task ends (qp0182 §1, measured), so the usual end is
  `adopted`, at once.
- **A slot switch can leave the row bare for a moment.** The old slot's row goes stale in 90 s. The new slot's sweep
  starts a watch within about 2 minutes (qp0182 (2)).
- **Background work that is not a task of the CLI process does not spin** (crons, `ScheduleWakeup`, cloud routines),
  as on the status line ([qxqxj4](qxqxj4-the-status-line-shows-background-work-by-kind.md) §1).
- **One more write per change of kind.** A turn that ends with work left beats the row once more, as `background`.
