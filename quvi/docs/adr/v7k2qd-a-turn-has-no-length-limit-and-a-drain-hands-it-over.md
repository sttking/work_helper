# v7k2qd. A conversation turn has no length limit, only a silence limit — and a deploy's drain hands a long turn to the new slot instead of waiting for it — Decision Record

> Partly superseded 2026-11-17: the handover gap — the new slot finds the turn at its next sweep, 15 seconds rather than 2 minutes. The rest stands.

> Date: 2026-10-01
> Affects: `../spec/claude_agent_harness.md` (the agent session) · `../spec/deploy_runtime.md` (inflight, I7) · `../spec/console_chat.md` (I42c) · `../spec/quvi_link.md` (I16) · `../cp_share/deployment.md` · `server/src/modules/orchestrator/{OrchestratorTurnService,OrchestratorSandboxService}.ts` · `server/src/modules/quvi/QuviRelayTokenService.ts` · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/modules/chat/ConversationLogService.ts` · `sandbox/agent-session/{session-core,attach}.mjs` · ADR [qp0028](qp0028-conversation-sandbox-orchestrator.md) (9), [qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md) (10), [qp0182](qp0182-background-work-outlives-the-turn.md)

## 0. Summary / TL;DR

An agent can work on its own for hours. q-play assumed a conversation turn ends within 30 minutes, in three places, and
one of them held deploys back. Issue #976.

- **A turn's length has no limit.** What is stopped is a turn that has gone silent: nothing in its stream for 15 minutes,
  a sub-agent's lines and the answer's drafts included. The session is asked to stop it, and the answer says so.
- **A draining slot takes on nothing new.** When a deploy retires a slot, its waiting watches end at once. A turn a
  session starts on its own then goes to the new slot.
- **A drain waits at most 10 minutes for a conversation turn.** After that the old slot lets go of the turns it still
  streams. Each turn goes on in its sandbox, and the new slot takes it over and answers it.
- **A turn token lives 40 minutes from its issue or its last extension.** The slot holding a turn or a watch extends its
  tokens every 20 minutes. A token a slot lets go of is left to expire rather than revoked, since the session still
  runs on it until the new slot puts its own on.

## 1. Context

- **What happened (2026-10-01, measured from control-plane, control-plane#66).** A session started a turn on its own
  (ADR qp0182) at 07:00:14 UTC on slot 10006, then the active one.
  - A deploy at 07:02:47 began draining 10006 with that turn running.
  - The turn ran 2934 s with 80 tool calls, until 07:49:08.
  - The drain ended at 07:50:50, past its 1800 s window. Three green commits waited 30–37 minutes for it.
  - A turn the slot adopted had no time limit at all, while one a person started was cut at 30 minutes.
- **The 30-minute cap cut real work.** Since 09-28, three person-started turns ended at 1801–1803 s. Each was in the
  middle of 94 to 253 tool calls and ended with an 11-character answer.
- **Turn lengths since 09-28** (`workflow`, `answered_at - asked_at`; queueing included, so the upper percentiles are an
  upper bound):

  | | n | p50 | p90 | p95 | p99 |
  |---|---|---|---|---|---|
  | started by a person | 2083 | 30 s | 140 s | 321 s | 1041 s |
  | started by the session (since 09-30) | 84 | 53 s | 476 s | 731 s | 1437 s |

- **How long drains waited on conversation turns.** The journal held 35 drains between 2026-09-30 22:23 and 2026-10-01
  09:41 UTC.

  | wait N (min) | 1 | 2 | 5 | 10 | 15 | 20 | 30 |
  |---|---|---|---|---|---|---|---|
  | drains whose turns reached 0 within N | 37% | 46% | 60% | 71% | 77% | 91% | 97% |

  - In 4 of the 35 drains the count of turns rose after the drain began. The draining slot was still adopting turns.
  - Other work also held drains, more than 15 minutes in 6 of the 35 (at most 1572 s).
- **Turn tokens expired under a long turn.** A token's expiry was its issue plus the turn limit plus 10 minutes.
  The issuing slot answers from memory, which has no expiry, but the other slot reads the DB row. After the 07:02
  deploy the turn's relay calls reached 10004, whose view of its tokens ended at 07:40.
- **The premise (2026-10-01).** Agents will run for hours on their own, and not every conversation does. The
  design must not sort turns into long and short in advance, because a turn's length is not known when it starts.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) A turn's length | No limit | §1, three turns cut at 30 min mid-work | decided 2026-10-01 |
| (2) A hung turn | Stopped when its stream says nothing for 15 min (`silence-timeout`). Every line counts: a sub-agent's, a draft's. The session is asked to stop the turn, and the attach is cut after a 10 s grace. The answer ends with a line saying it was stopped for silence. A person-started turn and an adopted one alike | A single foreground Bash call is silent for at most 10 min (Claude Code's own limit). Longer work goes to the background, where no turn runs | decided 2026-10-01; 15 = 10 + margin |
| (3) A draining slot and new work | At drain start it ends its waiting watches. It starts no watch. A turn that ends on it leaves its tokens to the new slot's watch | 4 of 35 drains rose after their start | issue #976 point 2 |
| (4) A drain and a turn it streams | It waits up to 10 min (`drain-handover`). Then it asks each session to let go of this slot's connection, and the session keeps the turn's lines. The new slot's sweep (every 2 min, ADR qp0182) takes it over, as does a message from the person. A sandbox of an older image, which cannot let go, has its attach cut, and the session keeps the turn all the same | §1 drain table: 71% end within 10 min | decided 2026-10-01 |
| (5) What the person sees of a handed-over turn | The progress message so far ends with "새 버전으로 넘겨 이어서 작업해요 — 답은 이어서 와요", with the result files made so far. The new slot posts the rest and the answer as a new message. It answers the question still open rather than recording a question of its own | — | a turn is one question and one answer in `workflow` |
| (6) A turn token's life | 40 min from issue or last extension (`turn-token-ttl`), no longer tied to the turn limit. Every set a slot holds on a session, a turn's or a watch's, is extended every 20 min. A set a slot lets go of (a handover, a draining slot) is left to expire, not revoked | §1, the 07:40 expiry | decided 2026-10-01, keeping 40/20: one missed extension does not end a token |
| (7) Whose connection is let go | Every request names its app slot (`QPLAY_APP_SLOT`). `release` ends only that slot's streaming turn and waiting watch, or only the watch when asked | — | the two slots overlap during a switch; one must not cut the other's |

## 3. Alternatives

- **Put the 30-minute cap on adopted turns too** (the issue's first proposal). It bounds the drain, but it cuts every
  turn that works longer, and a deploy still waits up to 30 minutes.
- **Hand over at once (no wait).** The deploy never waits on a conversation. But every short turn would pay the cost of
  a handover, its answer split across two messages, and most turns end within minutes (§1).
- **Wait without a bound and only stop adopting.** It is the smallest change, but a deploy waits as long as the longest
  turn — 37 minutes on 2026-10-01, hours by the premise.
- **Cut the `docker exec` client instead of asking the session.** It is what a slot's stop does. Whether the process
  inside ends when its client is killed was not verified. If it does not, the session keeps streaming to a dead
  connection and no slot can take the turn over. An explicit request is deterministic.
- **Put fresh tokens on the running session instead of extending them.** Replacing the MCP servers mid-turn may break a
  call in flight, which was not measured. Extending the expiry in the shared DB changes nothing inside the sandbox.
- **Carry the progress message across the slots** (edit the same message from the new slot). It needs its name and its
  steps kept somewhere both slots read, a new column or a field in the session's route. Left for later. The ending line
  of decision (5) tells the person what happens instead.

## 4. Consequences

- **A turn that straddles a deploy answers in two messages.** The first ends with the handover line, the second carries
  on. Deploys run tens of times a day, so a person who runs turns longer than 10 minutes will see this.
- **The handover gap.** The new slot takes the turn over at its next sweep (every 15 seconds), or at once if the person writes.
  Until then nothing new appears on the screen. The turn itself does not pause, and its tokens stay valid.
- **The held lines span only the gap.** The session keeps at most 2000 lines of a turn nobody streams (ADR qp0182). They
  start when the old slot lets go, so a turn hours long does not fill them.
- **A drain still waits for other work** — builds, seed bring-up, jobs — up to 26 minutes measured. Handing a turn over
  shortens a drain to the longer of 10 minutes and that work.
- **A foreground call silent for over 15 minutes is stopped.** An MCP call with no timeout of its own would be one. MCP
  calls' own timeouts were not checked.
- **What a handed-over turn writes to the person's memory after the handover is not taken back.** The old slot takes
  back what was written up to then. The rest is overwritten when the next turn lays the memory again, as for a turn
  the session starts on its own (ADR qp0182).
- **The read-only GitHub installation token still expires in an hour.** It is used only when the GitHub relay is off,
  and it is not extended.
