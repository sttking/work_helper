# crhp11. Tool history is written at call time in the turn record — Decision Record

> Date: 2026-12-14
> Decision: a `quvi-agent` turn's tool calls are recorded where every conversation turn already keeps them — the tool history of the turn record (CNM-I14) — and the history is written call by call while the turn runs, not at its end. What the chat keeps of a call's input and output stays as ADR qp0169 decided; the turn record stays read only, read across people by control-plane (ADR qp0176).
> Rejected: tool calls as Node rows of the quvi trace with masked, bounded input and output (ADR hspwxm) — a second store of the same turn beside the one the conversation already owns, and it would keep MCP results that qp0169 decided never to keep; a store of `quvi-agent`'s own — a third owner.
> 영향 도메인: conversation_model · trace

## 1. Context

Issue #10461 found that a turn's tool history is filled only when the turn ends, so an open turn shows no tool calls, and that a finished turn keeps no input or output. ADR hspwxm answered by recording the calls as trace Nodes. That overlooked that the conversation turn record and its tool history are already designed (CNM), that what the chat keeps of input and output was already decided (qp0169: cut, never kept for MCP results), and that the turn tables are the trace control-plane reads (qp0176).

## 2. Decision

- The tool history of a turn record is written as the turn runs: a call is added when it starts (not collected), and its end sets success or failure, the end time and the failure's code. A stop by a person or by the call's time limit is recorded as such.
- Input and output keep qp0169's rule; the tool history holds neither.
- The turn record is read only, and what a reader sees is not copied elsewhere (CNM-I18).
- Usage (who called what, how often it failed) is read from the tool history of the turn records. No second store is made.

## 3. Why

One turn, one record, one reading path. The cheapest way to show an open turn's progress is to stop waiting for the turn's end to write what is already known; the 3-state success already has the value for a call in progress.

## 4. Consequences

- **`conversation_model.md`** — CNM-I3, CNM-C3 and CNM-I14 write the tool history at call time; CNM-I18 is the read-only, no-copy rule.
- **`trace.md`** — TR-I24, TR-I25 and TR-C6 are retired; their IDs stay empty. The trace keeps recording LLM calls and the nodes quvi itself runs.
