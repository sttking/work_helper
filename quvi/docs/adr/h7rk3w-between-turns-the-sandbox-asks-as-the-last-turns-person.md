# h7rk3w. Between turns, what the sandbox asks for is asked by the last turn's person — Decision Record

> Date: 2026-12-25
> Decision: with no turn running, the owner lookup answers the person of the conversation's last turn instead of null, until the container is cleared for another person.
> Rejected: keeping null between turns — background work of the person's own is refused halfway; answering only while a background process is seen — the request itself comes from one, and the marks a process carries can be lost; the conversation's maker — a participant's work would go out under another's name
> 관계: replaces the last consequence of [c4vx8n](c4vx8n-a-command-left-running-is-waited-for-by-the-app-for-every-orchestrator.md) §3
> 영향 도메인: `sandbox`

## 1. Context

Background work goes on after the turn that started it. A service beside quring that acts for the person asking was told "no one" once the turn ended (#11452), so `gh` in such work was refused with 401 (#12489). Null was the safe answer then: a process one person left could still be there in another person's turn, and nothing said whose it was.

## 2. Decision

- With no turn running, `owner` is the last turn's person. A turn with no person counts as the maker's, as before.
- It is null from the moment the container is cleared for another person until that person's turn is recorded.
- It is null when that person has left the conversation, when their account is not active, and when the conversation has ended.
- The remote server commands (RD-I11) do not follow: they still need a running turn of the maker.

## 3. Why

SBX-I19 (ADR t6wq3p) now ends every process of the last person before another person's turn. So between turns the container holds only the last person's processes, and the answer is known rather than guessed.

## 4. Consequences

- **`sandbox.md`** — SBX-C5 says who `owner` is between turns.

## 5. Intended asymmetries / exceptions

That the container was cleared is remembered by the instance that cleared it. If the next person's turn runs but cannot be recorded, and the agent restarts or another instance is asked, the answer is the earlier person until a turn is recorded. SBX-I19 has the same limit for such a turn.

## Appendix

### Changelog
- **2026-12-25** — Written. Issue #12489.
