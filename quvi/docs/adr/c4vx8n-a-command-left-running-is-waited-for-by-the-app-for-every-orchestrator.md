# c4vx8n. A command left running is waited for by the app, for every orchestrator — Decision Record

> ⚠️ **Partially superseded by ADR [h7rk3w](h7rk3w-between-turns-the-sandbox-asks-as-the-last-turns-person.md)** (2026-12-25) — §3's last consequence: between turns such a service hears the last turn's person, so a left command can push in that person's name. Everything else holds.
>
> Date: 2026-12-25
> Decision: `WaitFor` also takes a command. The app starts it in the conversation's sandbox, detached from the turn, and its end is told as the news of any wait is. What Claude Code keeps running by itself stays as it is and is shown as the same state, background.
> Rejected: background work built into each orchestrator's adapter — three ways to start, watch, tell and lose the same thing, and Codex has none to build on; a tool of its own — the deadline, the telling, the limit of turns without the person, the list and the cancelling would all be a second copy; turning Claude Code's own background work off — its shell is what the model was trained on
> 영향 도메인: `session_wait.md` (SWT-I8) · `conversation_list.md` (CVL-A1) · `sandbox.md` (SBX-I5)

## 1. Context

A person who asks "go on when the build has finished" got that only where Claude Code ran the conversation (#12463). The other two held the
turn open or waited for the person to speak again. ADR w8tq5r had already given every conversation one way to be told of something later.

## 2. Decision

- **The wait is the same row.** Its source is the sandbox in place of a server, so restarts, several instances, the deadline and the order
  of telling need nothing new. No column was added.
- **The exit code is a file in the volume.** It outlives the call, the agent and the container, so a command that ended while the agent was
  down is told as ended. A process that is gone without that file is told as gone.
- **The shell's rules hold.** Who may not run a command, or must be asked first, cannot leave one running either.

## 3. Consequences

- News comes up to about a minute and a quarter after the end, where Claude Code's own comes at once.
- A command goes on only as long as its container. Replacing the container for a new image or profile ends it, and that is told.
- A service that asks who is asking (SBX-C5) hears nobody between turns, so a left command cannot push to a repository in the person's name.
  This is as true of Claude Code's own background work.
