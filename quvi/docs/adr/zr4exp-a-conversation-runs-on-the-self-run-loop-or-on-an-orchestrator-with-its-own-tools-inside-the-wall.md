# zr4exp. A conversation runs on the self-run loop or on Claude Code or Codex with their own tools inside the wall — Decision Record

⚠️ **Partially superseded by ADR [1aexlc](1aexlc-a-conversation-moves-between-orchestrators-and-carries-its-context.md)** (2026-12-24) — §2 "Changing it" and the third reason of §3 (a session keeps its orchestrator): a conversation moves between turns and carries its context. The two shapes, the wall, the relay's list, the pick at opening and the credentials stand.

> Date: 2026-12-19
> Decision: quring's agent context is one of two shapes, chosen per conversation session — (A) the quring harness with a registered LLM (`native`), or (B) Claude Code or Codex using their own tools inside the conversation's container wall plus the few tools only quring has. The three orchestrators stand at the same time in one deployment, a session is opened on one and keeps it, and each orchestrator's credentials are counted on their own.
> Rejected: keep (B) relay-only — it reduces Claude Code or Codex to a model that imitates quring's tools, and spends what each does best; (B) with its own tools but no wall — measured to run the shell on the host without asking; one orchestrator per deployment — a deployment needs a model of its own for some work and Claude Code or Codex for other work at once; switching orchestrator inside a session — the transcript or thread is the orchestrator's own and a switch carries no context.
> 영향 도메인: orchestrator_adapter, sandbox, conversation_model, console_chat, quring_trigger

## 1. Context

- quring-agent had one adapter per deployment (`native`, `claude` or `codex`), advertised as one `adapter` in the capabilities. The self-run loop is (A), and it dies at its first turn when no model follows the deployment.
- The adapters for Claude Code and Codex existed, but AGH-I23 opened them with every tool of their own switched off — shell, file edits, apps, plugins, sub-agents, search, images — and with their approvals and sandbox policy off, so the model saw only the relay. The reason was measured: on a real app-server with approvals never asked and an outer sandbox only declared, the orchestrator ran its shell on the host without asking, and accepted an MCP elicitation without asking the client.
- Most of what quring's own tools do (shell, file work, search, sub-agents, plan keeping) Claude Code and Codex already do, and better. What only quring has is Quvi App, canvas, the audit log, MCP Server registration, report move, context editing, triggers and the tools of the attached MCP servers. The CTO asked (2026-12-19) that quring run on Claude Code or Codex given those few tools, and that within one deployment one conversation session can run on Codex, another on Claude Code and another on the quring harness with an LLM.
- q-play's own conversations already work this way: the container is the wall and Claude Code uses all its tools inside it (ADR qp0028).

## 2. Decision

| Decision | Value |
|---|---|
| The agent context | (A) `native`: quring harness and a registered LLM. (B) `claude` or `codex`: the orchestrator's own tools plus quring-only tools through the relay. Both end on the same conversation screen, record, write confirmation, audit and the person's tokens (AGH-I19, AGH-I26) |
| The wall of (B) | The conversation's container (tier `container` or `pod`). At tier `none` there is no wall and (B) is not run |
| The relay's list for (B) | Quring-only tools and attached MCP servers' tools; a tool an own tool already does is taken out of the list. The overlap table is written in the PR that changes the code |
| The pick | Per conversation session, in the order the model and effort already use (AGH-C15): the session's own, then the trigger's, then what the request names if the person may choose, then the person's default, then the deployment's. It is written to the session record |
| Changing it | Not inside a session; a new session is opened |
| Credentials | Counted per orchestrator; one empty pool stops only its own sessions |

## 3. Why

- A gate placed in the orchestrator is no gate, so the wall must be outside it. With a wall there is no reason to switch the orchestrator's tools off, and switching them off costs what Claude Code and Codex are for.
- One list of quring's tools beside the orchestrator's own would make the model choose between two shells, two searches and two plans; the relay therefore gives only what the orchestrator lacks.
- The transcript of Claude Code and the thread of Codex are the orchestrator's own and are tied to a lease (AGH-A8); a session that changed orchestrator would continue with none of its context, so a new session says honestly what the person gets.

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I23 is removed. AGH-I30 (own tools only inside the wall), AGH-I31 (the relay's list), AGH-I32 (credentials per orchestrator), AGH-C16 (the pick), AGH-C17 (the capabilities list) and AGH-A12 (a session keeps its orchestrator) are new.
- **`sandbox.md`** — how the wall reaches the relay and the provider stays the one open question; until it closes neither Claude Code nor Codex is listed as available.
- **Not yet in a spec** — the screen's picker and header, and a trigger's own orchestrator, are carried in AGH-C16; `console_chat` and `quring_trigger` take their screen and field rules when the code for them is written.

## 5. Intended asymmetries / exceptions

- The self-run loop is offered all of quring's tools, the other two a subtraction of them; the difference is the orchestrators' own tools, not a different set of rules.

## Appendix

### Changelog
- **2026-12-19** — Written from daquv-core/quvi#11275.
