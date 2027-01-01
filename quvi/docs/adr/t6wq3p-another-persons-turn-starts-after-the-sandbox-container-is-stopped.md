# t6wq3p. Another person's turn starts after the conversation's sandbox container is stopped — Decision Record

> Date: 2026-12-25
> Decision: when a turn acts for a person other than the last turn's, the orchestrator's session is closed and the conversation's container is stopped before the turn starts. The last person's background work is ended without asking, and the conversation says so.
> Rejected: ending only the last person's processes — one that changed its environment or parent is missed, so it cannot be called complete; a container per person inside a conversation — it also closes the files, but changes one container and volume per conversation and how files are shared; refusing `gh` and `git` in a conversation of several people — no code work there, and turns opened by background work stay open; a token per turn inside the sandbox — processes of one user read each other's, so it proves nothing
> 영향 도메인: `sandbox`

## 1. Context

A conversation has one container, and its participants' turns share it. A service beside quring finds the conversation by the container's address and acts as the person of the running turn; it cannot tell which process called. A process one person left running therefore acted as the next person when it called during their turn. An orchestrator that brings its own tools also begins a turn by itself when a background work ends, so the end of one person's work could open a turn with another's standing.

## 2. Decision

- The person a turn acts for is compared with the last recorded turn's. A turn with no person counts as the maker's, as it does for the service that asks.
- When they differ, the session is closed and the container stopped before the turn starts. The volume is kept.
- When it cannot be said that the container stopped, the turn does not start.
- The last person's background work is ended at once. The next person is not asked: they would be deciding over work that is not theirs, and their turn would wait on the answer.
- A message of another person never joins a running turn, whichever orchestrator runs it.

## 3. Why

Stopping the container is the only one of the ways inside today's structure whose result can be stated: no process is left. The price falls only where the person changes — their first answer comes later and the other's background work is lost — and a conversation one person uses does not pay it.

## 4. Consequences

- **`sandbox.md`** — SBX-I19 is new and holds the rule and what it does not cover.

## 5. Intended asymmetries / exceptions

Files stay. A git hook or a script the last person left in the volume runs with the next person's standing when that person's turn runs it. This is accepted: closing it needs a container and a volume per person.

## Appendix

### Changelog
- **2026-12-25** — Written. The decision was made in issue #12451.
