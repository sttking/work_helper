# mpx842. A turn nobody streams is handed to a watch on the credentials it runs on — Decision Record

> Date: 2026-10-20
> Affects: `../spec/console_chat.md` (I42b) · `sandbox/agent-session/session-core.mjs` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · ADR [m7c4kq](m7c4kq-while-background-work-runs-the-session-keeps-its-credentials.md) ((1)) · ADR [qp0182](qp0182-background-work-outlives-the-turn.md)

## 0. Summary / TL;DR

A watch that arrives while the session runs a turn nobody streams put its fresh credentials on the session first, and
only then took the turn. Putting a set on reconnects the session's MCP servers in the middle of that turn, and nothing
bounds how long it takes. Now, when the app still holds the credentials on the session, a turn nobody streams counts
as work running on them, as background work already does (m7c4kq (1)): the set stays, and the watch takes the turn at
once.

The app also writes down every watch it starts and how each attach ends. When an attach ends without a line from the
session, and the session still runs or holds a turn, the session is told to let go of this slot's connections and the
watch attaches again.

## 1. Context

- **What happened (#1301, 2026-10-19 22:53–22:57 UTC).** A person sent `/compact`, then a message while it ran. The
  message joined the compact turn, which ended with an empty answer at 22:54:53; the session then began a turn of its
  own for the message. A watch attached at 22:54:54, and the session took its `watch` with that turn running. The app
  never wrote down taking a turn over, no progress or answer reached the thread, and the three messages after it all
  joined a running turn. So the session had a connection streaming the turn, and the app did not read it. Two watch
  attaches were still alive in the sandbox at 23:01. At a deploy's drain at 23:14 the app held no watch of this session.
- **Not confirmed.** Why the app's watch ended without the turn is not in any log: the session wrote no line between
  taking `watch` and handing a turn over, and the app wrote none when a watch ended without one. The sandbox was
  removed with the conversation at 23:23, and nothing more could be read from it.
- **The suspected window.** Between taking `watch` and sending `adopted`, the session waited for the fresh set to go on
  (`applyFlagSettings`, then `setMcpServers`), with no bound and no line on the connection. A connection the app gave
  up on in that window still became the turn's owner when the wait ended.
- **The set is the previous turn's.** A watch started at a turn's end holds that turn's credentials, and the turn it
  takes started on them.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) A turn nobody streams is work on the credentials | A watch that arrives while one runs keeps the set on the session when the app says it holds them (`QPLAY_KEEP_CREDENTIALS`), and says `kept` on `adopted` | #1301 (§1) | decided 2026-10-20; the same reason as m7c4kq (1): a swap reconnects MCP servers under work already running |
| (2) What the app writes down | A line when a watch starts, and one for every attach that ends without taking a turn, with the session's last control line | #1301: the absence of a line could not be read as anything | decided 2026-10-20 |
| (3) An attach cut without a line from the session | When the session still runs or holds a turn and this slot streams nothing of it, the session lets go of this slot's connections (`release`, scope `turn`), and the watch attaches again after the lost-stream wait | the session ends a watch with a control line on every path | decided 2026-10-20 |
| (4) What the session writes down | The time the credentials took before a watch takes a turn | — | — |

## 3. Alternatives

- **Send `adopted` first and swap after.** The app revokes the set it handed over once the session says the fresh one
  is on; the turn would then run on a revoked set.
- **Bound the swap with a timeout.** Needs a number nobody has measured, and a swap that finishes after the bound puts
  on a set the app has already revoked.
- **Only add the lines, and fix once it happens again.** Leaves the suspected window open. Not chosen (2026-10-20).

## 4. Consequences

- A turn the session carries on with runs on the previous turn's credentials to its end, as background work does. The
  watch holds and extends them (m7c4kq (5)); the next request after it puts its own on.
- Without `QPLAY_KEEP_CREDENTIALS` (a sweep's watch, another slot's set), the fresh set still goes on first, and that
  window remains; the new lines show how long it took.
- If the cause of #1301 was something else, it is not fixed here. The lines are what tells the next time apart.
