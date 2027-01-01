# jwy88z. Query breakdown rides every channel that returns a result — Decision Record

> Date: 2026-11-20
> Decision: An item query's breakdown is carried by every response that returns its result — the chat envelope, the
> direct `/nl2sql` response, the data surface's `AskData` answers and its direct SQL and Data Endpoint results, and the
> tables the chat Orchestrator delegated. On the data surface it travels without the machine-only `deep` key.
> Rejected: leaving AskData items without a breakdown to keep answers small — the person the result reaches loses the
> only check a non-SQL reader has; carrying the breakdown only behind an opt-in argument — the caller that most needs it
> (a model presenting results to a person) is the one that would not know to ask.
> 영향 도메인: query_breakdown, mcp_server_forward, nl2sql_runtime

## 1. Context

QB-I9 named two channels, the chat envelope and the direct `/nl2sql` response. When the report surface's `Nl2sql` and
`GetResultPage` were folded into one `AskData` (ADR [ah9nf5](ah9nf5-mcp-report-surface-lets-the-outside-agent-author.md),
changelog 2026-09-29), its compacted item left the breakdown out: an answer that also carried failed attempts' breakdowns
ran to thousands of tokens and stalled report authoring. The chat Orchestrator then became a client of the same surface
(NR-I18), so its delegated tables reached the chat screen without a breakdown too — the screen QB-I9 was written for.

## 2. Decision

- The breakdown follows the result, not the door: every response that returns an item query's result carries it.
- A failed attempt carries none — that was the bulk of the token cost that removed it.
- On the data surface the `deep` key is left out; it is a Column Label input (CL-I5) the reader never uses.

## 3. Why

The breakdown is the means of trust between a result table and SQL text (QB §1), and a person reading a result does not
pick the door it came through: a question answered through an outside agent, an API or the chat Orchestrator needs the
check as much as one asked on the chat screen. The size concern was real but came from failed attempts and the `deep`
copy, both of which this decision keeps out.

## 4. Consequences

- **`query_breakdown.md`** — QB-I9 lists every channel; QB-A2 names each carrier and the `deep` exception.
- **`mcp_server_forward.md`** — MSF-DC2's AskData item lists `queryBreakdown`.
- **`nl2sql_runtime.md`** — NR-I18: a delegated table carries the breakdown its answer returned.

## Appendix

### Changelog
- **2026-11-20** — Written.
