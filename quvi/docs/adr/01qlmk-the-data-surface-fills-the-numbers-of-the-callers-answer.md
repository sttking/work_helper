# 01qlmk. The data surface fills the numbers of the caller's answer — `MakeDataResponse` and its MCP Apps card — Decision Record

⚠️ **Partially superseded by ADR [h4v8dn](h4v8dn-make-data-response-reports-failures-like-a-linter-and-lets-the-node-choose-the-exit.md)** (2026-11-02) — decision 3's failure result: the reason and the tables' columns become a per-hole report with the rule broken, a fix and an example, and repeated failure ends in an exit the SQL_AGENT node chooses. "Nothing is half-filled" holds.

> Date: 2026-10-30
> Decision: the data surface (`quvi-data`) gains `MakeDataResponse`: the caller writes the answer sentence with each number left as
>   a `{…}` hole, and QUVI fills every hole from all rows of an AskData item or a SELECT. The result goes back as text, as an
>   MCP Apps card for clients that render one, and as a card above the answer in chat.
> Rejected: telling the orchestrator in a prompt to quote numbers exactly — the reader is any client's model, and an
>   instruction does not stop it mistyping a digit; checking the final answer's numbers server-side — the surface never sees
>   an outside client's final answer; QUVI writing the answer again (RESPONDENT) — the caller still rewrites it in its own
>   words, so the numbers pass through a model once more; `annotations.audience: ["user"]` — the major clients ignore it.
> 영향 도메인: mcp_server_forward · nl2sql_runtime · web_integration

## 1. Context

QUVI's product is the data surface (m8qx2c, ivxzbl): outside orchestrators (Claude, ChatGPT, Gemini, a customer's own) and
chat's Orchestrator get SQL and rows from it and write the answer themselves. In practice those answers often carry numbers
that are not in the rows: a total computed from a 20-row `sample`, a value picked from the wrong row, a long figure with a
digit dropped, a percentage done in the model's head. When an agent built on QUVI's MCP gets a number wrong, the person blames
QUVI, not the agent vendor — the surface was designed so the model had to copy and compute.

Two adopted records stood in the way:

- **ivxzbl** removed the answer template evaluator along with RESPONDENT: QUVI does not write the answer.
- **t2kb6m** decision 1: the data surface adds no computation tools; computing on a returned table is the consumer's.

Neither anticipated that the consumer computing is exactly where the wrong numbers come from.

## 2. Decision

1. **The data surface gets `MakeDataResponse(template, tables)`.** `tables` is a list of AskData items (`workflowId`,
   `index`) or SELECTs (`sql`), read as `table1`, `table2`, … The `template` is the caller's sentence with Python f-string
   holes over those tables (`{table1['amount'].sum():,.0f}`). QUVI evaluates each hole over **all** rows, never a sample,
   and returns `text`. The caller still writes what the sentence says; QUVI writes only the values.
2. **Rows are read exactly as the person reads them elsewhere.** An AskData item is read through the row path with the
   viewer's masking (only the caller's own successful items). A SELECT goes through the same gate as `ExecuteSql` and is
   accepted only where `ExecuteSql` itself stands for that person (linked to SQL_AGENT and allowed by Tool Policy), so
   this tool never opens a door that `ExecuteSql`'s policy closed. Masked values stay masked, so a masked column cannot be
   summed.
3. **Nothing is half-filled.** A hole that cannot be filled (unknown column, a cell that is not a number, division by zero)
   fails the whole call with the reason and each table's columns, so the caller fixes the hole and calls again. A table
   above the row ceiling (`quvi.mcp-server.data-response.max-rows`, default 100,000) is refused: counting a prefix gives a
   wrong number, so the caller aggregates in SQL instead.
4. **The exact sentence reaches the person without passing through a model where the client allows it.** The tool carries
   `_meta.ui.resourceUri` = `ui://quvi-data/data-response`, an MCP Apps card (SEP-1865) served by `resources/read` on the data
   surface. A client that renders MCP Apps shows `structuredContent` (`text`, the filled `parts` with each hole's
   expression, the source `tables`) as a card. Other clients get the same `text` in `content`.
5. **Chat shows the card too.** chat's Orchestrator receives `MakeDataResponse` from the surface like any outside client;
   the turn keeps each result and the chat answer carries it as a `data_response` content part, drawn as a card above the
   Orchestrator's answer and saved with the message. The next turn's history holds the card text before the answer, so
   the Orchestrator knows what numbers the person saw.
6. **Steering is by the tool, the server instructions and the result, not by a rejection.** The surface cannot see the final
   answer, so it cannot refuse an answer that skipped the tool. The tool description, the data surface `instructions`, each
   AskData item's `usableFor`, and the result's `notice` all point the model at it at the moment it holds the numbers.
   chat's Orchestrator prompt says the same.

## 3. Why

Responsibility for the numbers sits with whoever designs what the model has to do. MCP gives a server no control over a
client's final text, so the levers are what the server returns and what it can render itself. A filled template removes the
copying and the arithmetic; MCP Apps removes the last copy where supported (Claude web/desktop/mobile, ChatGPT business
plans, Cursor, VS Code). Where neither is used the risk is not zero, but copying one finished sentence is far rarer to get
wrong than picking and computing values from a table.

This revises ivxzbl and t2kb6m only as far as needed. ivxzbl's axis holds — QUVI does not write the answer, the caller does;
QUVI evaluates the caller's holes. t2kb6m's line between data and computation was drawn for analysis (models, breakdowns),
where an outside orchestrator's Python is the right place; the arithmetic of an answer sentence is different, because that is
where outside orchestrators go wrong, and every consumer needs it.

## 4. Consequences

- **`mcp_server_forward.md`** — MSF-DC2 lists `MakeDataResponse` and the card resource; MSF-DC3's structured results include it.
- **`nl2sql_runtime.md`** — NR-I18: the Orchestrator's data tools include `MakeDataResponse`; the answer carries its cards and
  history keeps their text.
- **`web_integration.md`** — WI-C8: the chat response carries `dataResponses`, drawn as a card above the answer.
- **ADR ivxzbl** — partially superseded: decision 8's removal of the answer template evaluator. The evaluator returns as the
  engine of this tool only; no node writes an answer.
- **ADR t2kb6m** — partially superseded: decision 1 no longer forbids every computation on the surface; filling an answer's
  numbers stands there. Analysis tools (`BreakdownMeasure` and the like) stay the Orchestrator's.

## 5. Intended asymmetries / exceptions

- **The card is a promise only where the client renders it.** A client without MCP Apps shows whatever its model writes
  around `text`; the surface cannot see or check it.
- **No `%` format.** The evaluator keeps the template grammar the old respondent used (`[,][.N][f|d]`); a percentage is
  written as `* 100` with `.Nf` and a literal `%`.

## Appendix

### Changelog
- **2026-10-30** — Written.
