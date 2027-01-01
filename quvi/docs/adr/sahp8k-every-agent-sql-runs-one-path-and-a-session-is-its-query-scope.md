# sahp8k. Every agent SQL outside the query agent runs one path, and a session is its Query Scope — Decision Record

⚠️ **Partially superseded by ADR [bvyksr](bvyksr-the-db-browser-editor-goes-through-the-query-guard-gate.md)** (2026-11-14) — §2 last bullet and the header's last Decision sentence: the DB browser editor goes through the Query Guard gate. The one path for agent SQL, the session as Query Scope and the shared judgment and measurement rule stay valid.

> Date: 2026-11-12
> Decision: `ExecuteSql` outside the query agent (QuviBot, the MCP surfaces, the Orchestrator through them), the SELECT
> tables of `MakeDataResponse` and the Gold SQL run check execute the way the query agent's `ExecuteSql` does: document
> functions, keep (`load`), assembly, analysis functions and the Query Guard gate. Their keep lives in a Query Scope of one
> session, closed once the session has gone 30 minutes (default) without using it. A SQL a person writes in the DB browser
> editor stays outside the Query Guard gate.
> Rejected: keep two execution paths and refuse what the second lacks — the second path silently missed every capability
> added to the first (analysis functions, document functions) and the Query Guard gate that YJ-Q029 puts on every path;
> run the second path through the query agent's state — a question's state carries attempts, answer items and masking
> registries keyed by one question, none of which a session has, and the session surfaces promise numbers that last across
> turns; a fresh Query Scope per call on a connection that keeps nothing between calls — every keep would be lost on
> return and only hold memory until swept.
> 영향 도메인: quvibot, mcp_server_forward, federation, query_guard_and_predict_timeout

## 1. Context

`ExecuteSql` had the same name and arguments everywhere, but two execution paths. The query agent's ran document
functions, keep, assembly and analysis functions, and judged each statement with Query Guard. The path for QuviBot and the
MCP surfaces went through the DB browser editor's gate and nothing else: an analysis function reached the source DB and
failed on its arguments, a document function reached the source DB as an unknown function, and no statement was judged
by Query Guard, although YJ-Q029 puts the gate wherever SQL leaves for a customer DB. `MakeDataResponse` and the Gold SQL
run check used that same path. The gap had grown one capability at a time, because each was added to the query agent's
handler and not to anything the other callers shared.

## 2. Decision

- One execution path for agent-written SQL outside the query agent. It does what the query agent does, in the same
  order: document functions first, then analysis-function expansion and assembly over kept results, then the gate (name
  and value resolution, read-only judgment, Access Rule), the Query Guard judgment and the source DB. Results are masked
  for the reader, as before.
- A session is the Query Scope there: one QuviBot session, one MCP session. A keep lasts until the session has gone 30
  minutes without using it (configurable). A connection that keeps nothing between calls (the stateless MCP revision) has
  no Query Scope; `load` and analysis functions are refused there with what to do instead.
- Reading on re-runs the statement of that result number, as before. The Query Guard gate judges every run, and only the
  first page's run time is recorded as a measurement — a windowed re-run is not the statement's cost.
- The Query Guard judgment and its measurement rule are one piece shared by every caller (query agent, federation
  extraction, this path).
- The DB browser editor stays outside the Query Guard gate: what a person types there is their own act.

## 3. Why

Capabilities kept missing from the second path because each was written where the query agent needed it. A single
path closes that for every later capability, and YJ-Q029's "every path" becomes a property of the path rather than a
checklist item per caller. A session is the only lifetime the surfaces without questions have; tying keep to it gives
QuviBot and outside agents the same combine-then-analyze steps the query agent has, and the idle limit bounds the memory a
forgotten session holds, since kept results count against the same concurrent-scope ceiling as questions.

## 4. Consequences

- **`quvibot.md`** — BOT-C25 states the shared execution and the session's Query Scope.
- **`mcp_server_forward.md`** — MSF-ID9 states the same for the DATA surface.
- **`federation.md`** — the Query Scope vocabulary covers a session as well as a question.
- **`query_guard_and_predict_timeout.md`** — YJ-Q029 already covers every path; nothing changes in its text.

## Appendix

### Changelog
- **2026-11-12** — Written. Settles the open decision of issue 3507 (one path, session as Query Scope) together with the
  Query Guard gap and the document-function refusal proposed in issue 2938, which this reverses into running them.
