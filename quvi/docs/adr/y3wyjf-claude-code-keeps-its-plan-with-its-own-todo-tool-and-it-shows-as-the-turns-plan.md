# y3wyjf. Claude Code keeps its plan with its own to-do tool, and it shows as the turn's plan — Decision Record

> Date: 2026-12-26
> Decision: a conversation on Claude Code is opened with Claude Code's own `TodoWrite` on, and what it is given is shown as the turn's
>   plan, where the plans of the self-run loop and Codex stand.
> Rejected: offer quring's `UpdatePlan` through the relay — AGH-I31 gives an orchestrator only what it does not bring, and it is
>   trained on its own; Claude Code's Task tools (`TaskCreate`, `TaskUpdate`, `TaskGet`, `TaskList`) — each call changes one line, so
>   the sidecar would have to hold the list and lose it with its process, while quring's plan is the whole list every time.
> 영향 도메인: orchestrator_adapter

## 1. Context

quring's rule is that a conversation feels the same whatever runs it. The self-run loop and Codex showed a plan; Claude Code showed
none (#12470). AGH-I31 left plan keeping to the orchestrator's own tool, but Claude Code offers one by default only to its older
models; newer ones need `CLAUDE_CODE_ENABLE_TODO_TOOLS=1` (https://code.claude.com/docs/en/agent-sdk/todo-tracking). Nor did the sidecar
turn such a tool into a plan: it would have been one more tool call.

## 2. Decision

- The sidecar opens Claude Code with `CLAUDE_CODE_ENABLE_TODO_TOOLS=1` and `CLAUDE_CODE_ENABLE_TASKS=0`. Measured on Claude Code
  2.1.354: this offers `TodoWrite` and changes no other tool; the first alone offers the four Task tools; the second alone offers none.
- A `TodoWrite` that Claude Code accepted becomes a `plan` item of the wire, and the adapter makes it the plan of the turn. The list is
  read from the call's result, which is what Claude Code took. A sub-agent's list is not shown.

## 3. Why

The plan on the screen is replaced whole under one id. `TodoWrite` says exactly that, so nothing has to be remembered between calls or
after a restart.

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-C9 says what the plan becomes; AGH-I31 says that an orchestrator that keeps one only when told is
  told to.
- An agent that does not know the `plan` item logs it as a debug notice and shows nothing, as before.
- Whether a turn has a plan stays the model's choice. If a later Claude Code drops `TodoWrite`, the sidecar's test on the real CLI
  fails at the upgrade.
