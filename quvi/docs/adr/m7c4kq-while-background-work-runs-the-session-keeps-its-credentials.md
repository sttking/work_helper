# m7c4kq. While background work runs, the session keeps the credentials it has — Decision Record

> Date: 2026-10-04
> Affects: `../spec/console_chat.md` (I42b) · `../spec/quvi_link.md` (I16, the turn token) · `sandbox/agent-session/session-core.mjs` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/claude/ClaudeStreamJson.ts` · ADR [qp0182](qp0182-background-work-outlives-the-turn.md) ((9))

## 0. Summary / TL;DR

qp0182 (9) put a fresh set of turn tokens on the session whenever a watch attached, and every person's turn does the same.
Putting a set on reconnects the session's MCP servers, and a subagent that is already running does not follow: every
MCP call it makes from then on fails. Background subagents therefore lost their tools as soon as the turn that started
them ended.

Now, while the session has background work and this app slot still holds the credentials on it, the session keeps
them. The fresh set a watch or a turn brought is revoked unused, and the held set is extended until the work is over.
The next request after that puts its own on, as before.

## 1. Context

- **What happened (2026-10-04).** A conversation started five subagents in the background to write column labels
  through a quvi connection's bot surface. All five stopped with an authentication refusal, in the same minute the
  session answered the first one's end. A second attempt with thirteen subagents failed within a minute of the turn's
  end with `not connected`; nine labels were written.
- **Measured (2026-10-04, a live conversation on production).** A background subagent called a read-only tool on
  `infra` ten times, 25 s apart. The call before the parent turn ended succeeded. The nine after it failed with
  `MCP server "infra" is not connected`, with no recovery over about four minutes. The same tool called from the next
  turn of the same session succeeded.
- **Why.** `setMcpServers` with a changed `Authorization` header replaces the server's connection. The session's own
  next call uses the new one. A subagent that started before the swap holds the closed one and is not given the new.
  The authentication refusal of the first attempt was not reproduced. The set before a swap is revoked ((9) of qp0182),
  which would refuse a connection still using it; that this is what happened there is not confirmed.
- **Every MCP server the app attaches is on a turn token** (the internal quvi, a quvi connection, preview, the
  infrastructure request, filebox, a registered server), so each is cut the same way.
- **qp0182 already holds other things still while work runs**: the sandbox, the Claude slot, and the session's process
  ((7), (8)).

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What stays while work runs | The whole set on the session: the MCP servers and the tools' env. A request (a watch's attach, a person's turn) that arrives while the session has live background work does not put its own on | measured (§1) | decided 2026-10-04, of: hold the swap while work runs / one token for the session's life / file an issue only |
| (2) Only what this slot holds | The app says with the request whether it still holds the credentials on the session (`QPLAY_KEEP_CREDENTIALS`): a watch that has a set handed to it. Without that the session puts the fresh set on, work or not | — | A set another slot issued cannot be extended from here and expires; keeping it would end the work's tools later and the session's with them |
| (3) What the session says | `kept` on `watching`, `adopted` and the turn-end `level` | — | The app must not revoke a set the session still runs on |
| (4) The set that was not put on | Revoked at once: a watch's when its attach ends, a turn's when the turn ends | — | A token nothing uses has no reason to live |
| (5) The set that is kept | Held by the watch and extended every 20 minutes with the slot's others (v7k2qd (6)), until a request puts its own on or the watch ends | — | — |
| (6) When it is replaced | By the first request after the background work is over — the watch's next attach after the turn that work started, or a person's turn | — | The swap is safe once nothing runs across it |

## 3. Alternatives

- **One token for the session's life.** Nothing is ever swapped, so nothing is cut. A token then lives as long as the
  conversation rather than a turn, and the pinning of a quvi connection's account to a turn (quvi_link I21) has to be
  restated per session. A larger change than the defect needs. Not chosen (2026-10-04).
- **Swap the tools' env but not the MCP servers.** The session would run on two sets at once, and the app would have
  to hold both. One set is simpler to reason about and to revoke.
- **Revoke the old set later, and still swap.** The measured failure is the swap itself (`not connected`), not the
  revocation.
- **Tell the model not to leave MCP work in the background.** A rule in a prompt is skipped on some turns, and the
  terminal has no such limit.

## 4. Consequences

- A change made while background work runs — a quvi connection's account or password, the conversation's setup —
  reaches the session at the first turn after the work is over, not the next turn. The relay still refuses a pinned
  connection whose account changed (quvi_link I21), so that connection's tools end in 401 until then.
- A turn token can now live longer than a turn and the watch after it: as long as the background work it carries.
- A deploy's slot switch still swaps: the new slot holds nothing on the session, so it puts its own on, and subagents
  running across the switch lose their MCP tools as before.
- A turn that stops on a question revokes its set at the stop, as before. Background work that turn started loses its
  tools there. Not changed here.
- An older sandbox image does not know the request's mark and swaps as before; an older app does not send it.
