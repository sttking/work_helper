# h4v8dn. `MakeDataResponse` reports a failed template like a linter, and the SQL_AGENT node chooses how to give up — Decision Record

> Date: 2026-11-02
> Decision: when a template cannot be filled, the error lists every failing hole with the rule it broke, how to fix it and an
>   example written with the real table and column; after 3 failures on the same table by the same person the error also tells
>   the model to stop calling the tool, and the SQL_AGENT node setting `dataResponseFallback` decides whether the model may then
>   answer from the rows it holds (on) or must state no figures (off, default).
> Rejected: a server-side fallback sentence with the result table, as the old respondent had — it hides that the number was not
>   filled by QUVI and would make every deployment accept unguaranteed answers; making the exit unconditional either way — some
>   deployments want an answer at any cost and others want no answer over a wrong figure; counting by MCP session — the
>   sessionless revision has none, and a count by the call's arguments never grows when the model changes its template.
> 영향 도메인: mcp_server_forward · nl2sql_runtime · pipeline

## 1. Context

ADR 01qlmk made a template that cannot be filled fail as a whole, with a reason and the tables' columns, so the caller fixes the
hole and calls again. On 2026-11-02 a Masahoe question ("this year's average margin of ranks 2–5 per track") showed what that
leaves out. The model tried a row filter inside a hole three ways (`.iloc[0]`, `.iloc[…]`, `.tolist()[…]`), each failed with a
message about a position or a number, and then it repeated the last call until the repeat limit (#2570, #2573, #2574) ended the
turn. The user got the result table and no sentence.

Three things were missing. The error did not name the hole or the rule: the grammar has no row filter (the old respondent prompt
said so, the tool description did not), but the message the model read was about something else. It gave no example. And the
repeat limit counts the same tool, arguments and result, so changing the template each time never reached it — and warning a
model that has no other route does not give it one.

## 2. Decision

1. **The error is a lint report.** `{"error":"TEMPLATE_NOT_FILLED","problems":[…],"tables":[…],"next":…}`. Every hole is
   evaluated on its own and every failure is listed, not the first. A problem carries `hole` (1-based; 0 for a syntax error
   outside any hole), `expression`, `rule`, `message`, `fix` and, where it can be written, `example`.
2. **`rule` is a closed set** — `FRAME_OPERATION`, `SLICE_OR_LAMBDA`, `UNKNOWN_COLUMN`, `UNKNOWN_NAME`, `TABLE_NOT_SPECIFIED`,
   `NOT_A_NUMBER`, `FORMAT_SPEC`, `POSITION_OUT_OF_RANGE`, `EMPTY_AGGREGATE`, `NOT_A_VALUE`, `DIVISION_BY_ZERO`, `SYNTAX`,
   `OTHER`. The grammar is unchanged: a hole still cannot filter, group, sort or slice rows; the report says so and points to SQL.
3. **The example names the failing hole's own table and column.** For a row filter it reads the column the expression read last
   (the value, not the condition); for an unknown column it names the closest real column. It never carries a cell value.
4. **The third failure on the same table adds `giveUp`.** The key is (person, the tables passed: AskData `workflowId`+`index` or
   the SQL text), whatever the template says. Success clears it; 30 minutes without a failure expires it. It is in-process, so a
   deployment of several instances gives the exit later, not wrongly. It does not block a call: a later call is still
   evaluated and can succeed.
5. **The node chooses the exit.** SQL_AGENT's node setting `dataResponseFallback` (default off):
   - on — stop calling the tool, answer from the rows already held, copy figures exactly, and tell the user QUVI did not compute them;
   - off — stop calling the tool, state no figures from these rows, and tell the user the figures could not be computed.

   It is read from the SQL_AGENT node of the person's Universe, apart from SQL access: a person without `ExecuteSql` still
   reaches the tool with AskData items.

## 3. Why

The report is what a linter gives a person: where, which rule, what instead. The tool description says what the grammar allows;
only a report of the model's own text can say which part of it broke the grammar. The old fallback sentence hid the failure and
dropped the guarantee the tool exists for; the exit keeps the failure visible and puts the choice to give up the guarantee in
the hands of whoever runs the deployment. Both choices end the loop — the off choice matters as much as the on one, because
without it the model keeps calling.

## 4. Consequences

- **`mcp_server_forward.md`** — MSF-DC2: the failure result and the exit.
- **`pipeline.md`** — the node setting is listed with the other SQL_AGENT switches.
- **ADR 01qlmk** — decision 3's "fails the whole call with the reason and each table's columns" is replaced by the report above;
  nothing is still half-filled.

## 5. Intended asymmetries / exceptions

- **The exit is guidance, not a refusal.** A model can ignore it; the surface cannot see its final answer (01qlmk decision 6).
- **Load refusals do not count.** A table the caller may not read, or a missing index, is a different problem from a template
  that cannot be filled; only the latter reaches the exit.

## Appendix

### Changelog
- **2026-11-02** — Written.
