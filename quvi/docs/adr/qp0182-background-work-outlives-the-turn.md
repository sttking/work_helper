# qp0182. Background work outlives the turn: the session keeps its sandbox and slot, and the app answers the turns it starts on its own — Decision Record

> Partly superseded 2026-10-04 by [m7c4kq](m7c4kq-while-background-work-runs-the-session-keeps-its-credentials.md): (9) — while background work runs and the slot still holds the credentials on the session, the session keeps them and the fresh set is revoked unused; putting a set on cuts a running subagent's MCP connections. The rest stands.

> Partly superseded 2026-11-17: the sweep's period is 15 seconds, not 2 minutes.

> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I42b) · `server/src/modules/quvi/QuviRelayTokenService.ts` (the lifetime note) · `sandbox/agent-session/{session-core,attach}.mjs` · `server/src/modules/orchestrator/{OrchestratorTurnService,OrchestratorSandboxService}.ts` · `server/src/modules/claude/ClaudeStreamJson.ts` · ADR [qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md) (§4, "a turn nobody streams is lost from the screen"), [qp0173](qp0173-sandbox-memory-ceilings.md)

## 0. Summary / TL;DR

In Claude Code's terminal, a turn can leave work running in the background, such as a shell command or subagents. When
that work ends, the session starts a turn of its own and carries on. In q-play that did not work, for three reasons:

- **Nothing was listening.** The app attaches to the session only while a person's turn streams (qp0154). A turn the
  session started on its own went to no connection, and its answer never reached the screen.
- **The sandbox was replaced under the work.** The next message could pick another Claude slot. It could also find a
  newer sandbox image or memory ceiling. Each of these replaces the container, and the background work ends with it.
- **The work ran on revoked credentials.** The turn's tokens were revoked when its segment ended.

Now:
- **The session reports what is left.** At a turn's end it sends a `level` line: live background work (the SDK's
  `background_tasks_changed`, ambient tasks left out) and whether it holds a turn nobody streamed.
- **The app watches while something is left.** It attaches with `watch` and takes over the turn the session starts on
  its own. It answers that turn in the thread the conversation last spoke in, with its tools and result files, and
  records it as a turn in `workflow`.
- **A turn nobody streams is kept.** If no watch is attached when the session starts a turn, or a connection drops
  mid-turn, the session keeps that turn's lines. The next `watch` or message gets them.
- **The sandbox and slot stay while work runs.** The session's Claude slot is not moved, and its container is not
  replaced for an older image or ceiling. The session is not reopened for a changed prompt, model or effort.
- **The work runs on live credentials.** A watch carries fresh turn tokens and puts them on the session. It revokes
  the set before them only after that, and renews its own every 20 minutes, under their expiry.

## 1. Context

- **What happened (2026-09-30, measured).** A person asked the conversation to finish #619.
  - The turn started three subagents in the background to split three classes, and ended at 19:32:59 KST.
  - At 19:36:20 the person asked about #614. The app picked another Claude slot (the conversation's containers show
    `business`, `daquv`, `kjw`, `develop` and `wonow` across turns).
  - `ensureRunning` removed the container and created a new one. The three subagents ended with it.
  - The resumed session answered nothing in 4 seconds, and the person saw "(답이 비어 있어요)".
  - No OOM and no daemon error were logged. The container's `sbJoin` times and the trace row are the evidence.
- **qp0154 already named part of this.** It pinned the slot only while a turn streams (§2 (13)). §4 recorded that a turn
  the session starts on its own after a turn ended "is shown only if a message arrives before it ends".
- **The SDK gives a level signal.** `background_tasks_changed` carries the full set of live background tasks on every
  change, with `ambient` marking tasks that are not activity. The set is per CLI process and empty when the process
  (re)starts. Background work ends with its process.
- **Measured with the SDK (0.3.284, 2026-09-30, a live CLI outside a container).** A turn started
  `sleep 20; echo PROBE_DONE` in the background and ended.
  - `background_tasks_changed` named the task just before that turn's `result`.
  - When the command ended, the session emitted `background_tasks_changed` (empty), `task_notification`, and a
    `system`/`init`. About 0.1 s later it began a turn of its own (`assistant`, tools, `result` "finished:
    PROBE_DONE") with no input.
  - The session core of this ADR ran against the same SDK gave the same result: a `watch` got `adopted` and that turn.
    With no watch attached, the turn was held, and a `watch` 20 s later got it whole.
- **Turn tokens expire.** A token lives from issue for the turn limit plus 10 minutes (30 + 10), and is revoked
  when its segment ends.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What the session reports | At each turn's end, a `{type: "q-play", event: "level"}` line just before `result`: `background` (the count of live non-ambient tasks), `held`, `route`. The same fields answer `status` | SDK type `SDKBackgroundTasksChangedMessage`; measured (§1) | The level is the SDK's own; counting edges could stick |
| (2) When the app watches | After every turn whose end carries a `level`. The session answers a watch `idle` once nothing has been left to wait for (no turn, no background work, no held turn) for 60 s. On the slot that runs the scheduler, every 2 minutes, any running session that reports work or a held turn and is not watched here | decided 2026-09-30 | A task's end and the turn it starts are two events, and the level can say "none left" just before that turn. The sweep covers a slot switch, which ends the old slot's watches |
| (3) One watch per session | A second watch replaces the first, which is told `replaced`. A turn's handover to a watch this slot already has renews it | — | Two slots overlap during a switch |
| (4) A turn nobody streams | Kept in the session (its messages, not the drafts, at most 2,000 lines) until a `watch` takes it. A message while that turn still runs joins it and gets its lines first; a message after it ended starts its own turn, whose end reports `held` so a watch follows | decided 2026-09-30; line cap arbitrary | Held rather than lost; qp0154 §4 lost it |
| (5) Where its answer goes | The route the app gave with the conversation's last message (`QPLAY_ROUTE`: space and thread). It is used only if the space is the session's own and the thread lies in it | — | The route comes back from inside the wall, where the model can write to the session's socket |
| (6) How its answer lands | Like a turn's: tools as they run, the answer in place of the progress message, `outputs/` files created during it, a question card if it asks. A `workflow` row with the question `(백그라운드 작업이 끝나 이어서 한 턴)`. The person's memory is not laid for it | — | The same screen and trace as a person's turn |
| (7) The slot and the sandbox while work runs | If the session reports work or a held turn when a message comes, the message keeps the session's Claude slot (even a limited one), and `ensureRunning` keeps a running container on that slot whose image or memory ceiling is older. The next turn after the work replaces it | measured incident above | Replacing the sandbox ends the work (the three subagents) |
| (8) Reopening the session | Not while background work runs, even when the prompt, model or effort changed | — | Reopening ends the CLI process, and the work with it |
| (9) Credentials | A watch opens a fresh set of turn tokens and the session puts them on at once (`applyFlagSettings`, `setMcpServers`), unless another connection is streaming a turn on its own. The set before them (the turn's, or the watch's last) is revoked only after that. A waiting watch renews every 20 minutes. The last set is revoked when the watch ends | decided 2026-09-30; 20 min arbitrary, under the 40 min token lifetime | "A request lives as long as the turn" (the relay's rule) now means the turn and the background work it left, with no gap and no expired token in between |
| (10) Activity | While background work runs, the session marks activity every 30 s | — | The sandbox's idle stop (2 h) must not stop running work |

## 3. Alternatives

- **Pin the slot only.** This keeps the sandbox, but the turn the session starts on its own is still lost from the
  screen, and the work still runs on revoked tokens.
- **A persistent stream per session from the app.** One long connection per conversation, whether or not anything
  runs, costs a `docker exec` per open conversation. It also has to be re-established after every slot switch.
- **Poll the transcript file.** The app would parse the Claude transcript itself, a format that is Claude Code's own,
  and would still not know when a turn begins.
- **Keep a turn's tokens alive for the whole idle window.** Simpler, but tokens would outlive the work by up to 2 hours
  and could expire under work that runs longer than their 40 minutes.
- **Refuse background work** (a system prompt rule). The terminal allows it, and people use it.

## 4. Consequences

- **A limited slot can stall a message.** While work runs, a message stays on the session's slot even when that slot
  is limited, as a joining message already does (qp0154 (13)). The message fails with the limit instead of moving.
- **A `status` call per turn.** A running sandbox is asked for its level before each turn: one short `docker exec`.
- **A watch per recent turn.** Each turn leaves a `docker exec` attached for up to 60 s. It stays attached as long as
  the session's background work runs.
- **The person's memory is not taken back from a turn the session started on its own.** What that turn writes to
  memory is replaced when the next person-started turn lays it again.
- **An older sandbox image does not report a level.** Its turns are not watched until the container is replaced at its
  next turn, which happens once per image change as before.
- **After a slot switch, a held turn waits for the new slot's sweep (every 15 seconds),** or for the person's next message.
