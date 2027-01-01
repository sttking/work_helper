# k7r2vd. A turn a restart cut off is continued in its conversation by a new turn — Decision Record

> Date: 2026-12-25
> Decision: after a restart, quring-agent opens a new turn in each conversation whose turn was cut off, as the same person, with words that tell it to check the current state first.
> Rejected: draining before a deployment — a turn has no length limit, and a crash has no drain; reopening the cut turn in place — a half-done tool call has no known result and a waiting card cannot be taken as approved; a new column marking "to be continued" — the turn records already say it
> 영향 도메인: `orchestrator_adapter`, `sub_session`

## 1. Context

Every deployment restarts quring-agent, and each turn it ran ended as cut off. A turn the default chat had opened was
reported there as failed, and the default chat could tell it to go on. A turn a trigger opened, a turn a person opened
and the default chat's own turn told nobody and waited until the person typed "go on".

## 2. Decision

- The sweep that records cut-off turns is followed by one that continues them. It reads the turn records only: the last
  agent turn of the conversation is `interrupted` with the reason `restarted` or `owner_lost`, and nothing stands after
  it. The new turn standing after the cut one is what makes it happen once.
- The person is the cut turn's. Reach, account and membership are checked when the new turn opens.
- A person's stop is noted on the running turn before the orchestrator is told, so a stop that a restart overtook ends
  as a person's stop.
- Continued turns are recorded as started by `restart`. Five of them cut off in a row end it.
- `QUVI_AGENT_RESTART_CONTINUATION_ENABLED` turns it off; it is on by default.

## 3. Why

A drain only moves the problem: with turns of an hour or more, a deployment either waits without end or cuts them
anyway. A new turn works for a crash too, and for every orchestrator, because each already knows how to open a
conversation again after a cut.

Repeating an outside write is the risk. The server cannot know whether a call that had no answer took effect, so the new
turn is told to look first, and every write that needs a card needs a new one.

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I21b.
- **`sub_session.md`** — the queue (SBS-I10) holds a cut turn's report while its continuation is awaited, and drops it
  when the continuation takes over the reporting.
- A turn that ended as `failed` is not continued: its cause is not a restart.

## 5. Intended asymmetries / exceptions

The limit continuation (AGH-I21a) has no count and this one has: a limited account is out of assignment, while a turn
that brings the server down would do so again.

## Appendix

### Changelog
- **2026-12-25** — Written.
