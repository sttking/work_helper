# hspwxm. `quvi-agent` tool calls are recorded in the trace when they start — Decision Record

⚠️ **Superseded by ADR [crhp11](crhp11-tool-history-is-written-at-call-time-in-the-turn-record.md)** (2026-12-14) — the whole decision: tool calls go to the turn record's tool history, not to trace Nodes. What stays true: a tool call is recorded when it starts, and the record is read only and not copied.

> Date: 2026-12-14
> Decision: a tool call `quvi-agent` makes in a turn is reported to quvi when it starts and again when it ends, and quvi keeps it as a Node of the turn's Workflow. Its input and output are kept the way a Generation's are — masked before storing, bounded, for the turn's own retention, opened under the turn's scope check, read-only. No second store is added.
> Rejected: a store of `quvi-agent`'s own (or the app's database) — a second owner of the same turn, with its own retention and access rules, away from the Masking and scope checks the trace already carries; keeping nothing but name, target and outcome (the state before this) — an operator cannot follow why a call failed once the sandbox is gone; keeping raw input and output for a period — copies customer data into a store that has no Masking in front of it.
> 영향 도메인: trace

## 1. Context

A turn run by `quvi-agent` (the deployment unit that runs the model loop and calls tools for a person) left only the question, the final answer, and each tool's name, target and success in the app's database. Tool input and output lived on the sandbox volume and went with it. Nothing was written until the turn ended, so an open turn showed no tool calls at all, and a finished one could not be followed back to why a call failed.

Input and output of a tool can be customer data. quvi already has one durable, scoped, masked place for what a turn did — the 4-layer trace (TR-I4) — with a retention setting (TR-C5) and one rule for who can open a turn (TR-I22).

## 2. Decision

- A tool call of a `quvi-agent` turn is a Node of that turn's Workflow. `quvi-agent` reports its start and its end; quvi creates and closes the Node (TR-C3). The Node is active while the call runs, so an open turn shows which tools were called, how many times, and which is still running.
- Input and output are kept as fields of the Node, masked before they are stored (TR-I17), cut to a deployment limit with the omitted length kept, and erased with the turn (TR-C5).
- Reading is read-only, under the turn's scope check; what is read is not copied to another place.
- Who called what and how often it failed is read from these Nodes. No separate usage store is made.

## 3. Why

The trace already answers the three questions the retention choice turns on — who may see it (TR-I22), what is masked before storage (TR-I17), and how long it lives (TR-C5). Reusing it adds no new copy of customer data and no second access rule to keep in step. A tool call is a step that ran, which is what a Node is (TR-I23); starting it at call time uses the active state a Node already has (TR-I11).

## 4. Consequences

- **`trace.md`** — TR-I24 (record at call start and end), TR-I25 (input and output kept, bounded, read-only), TR-C6 (usage read from the trace). Which entry row (TR-C1) a `quvi-agent` turn falls under is left as an open question there.
