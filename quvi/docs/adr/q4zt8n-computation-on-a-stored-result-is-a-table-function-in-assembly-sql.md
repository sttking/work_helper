# q4zt8n. Computation on a stored result is a table function in assembly SQL, not a tool — Decision Record

> Date: 2026-10-31
> Decision: the factors and probability of a 0/1 outcome and the breakdown of a change between two periods are computed
>   by the SQL agent, as `PREDICT_OUTCOME(…)` and `BREAKDOWN_MEASURE(…)` called in FROM of an assembly SELECT over a
>   stored result. The system expands each call — it runs the vetted computation on the stored result, stores its rows as
>   a new load and puts that load's name in the call's place. The table tools `PredictOutcome` and `BreakdownMeasure`
>   (chat Orchestrator built-ins and the data surface's `PredictOutcome`) go.
> Rejected: DuckDB macros the agent calls directly — the substrate driver is pinned at 1.0.0 (air-gap glibc floor) and its
>   macro expansion re-evaluates arguments inside lambdas, so a vetted statistic that matched scipy took 11 s at n = 100;
>   the agent writing the computation as SQL each time — a few hundred lines that are wrong without looking wrong;
>   keeping the tools beside the functions — two ways to the same number on two different nodes.
> 영향 도메인: federation · nl2sql_runtime · mcp_server_forward · agent_custom_context

⚠️ Supersedes ADR [t2kb6m](t2kb6m-compute-on-a-returned-table-is-the-chat-orchestrators-harness.md) (2026-10-23) decisions
1–3 and 5–6.

## 1. Context

- t2kb6m put computation on a returned table in chat's Orchestrator: the data surface delivers rows and computing is
  the consumer's, an outside orchestrator has its own Python, and chat's Orchestrator was the one consumer without it.
  So `PredictOutcome` and `BreakdownMeasure` took an `AskData` answer's table coordinate (`workflowId`, `index`), read
  the rows back from the result store into DuckDB and computed there.
- That made every such question two trips (ask, then compute on the coordinate) and gave the computation a second
  threshold of its own (an ownership check plus a masked-column check) beside the one the data agent's SQL already passes. And the argument "an
  outside orchestrator has Python" only holds once the rows have left: a normality test or a logistic fit over a
  million rows meant shipping a million rows (masked, budget-limited) to get a handful of numbers.
- Both computations already ran on the federation substrate (embedded DuckDB) over a loaded table, and the SQL agent
  can already store any SELECT's result there (`load`, FED-C4 row 5) and read it in assembly SQL (FED-C5). What it
  lacked was a way to call a vetted computation from that SQL.
- A rewrite of `FactorAnalysis` as plain DuckDB 1.0 SQL (recursive CTE Newton with Gauss–Jordan by `list_reduce`)
  reproduced its odds ratios, Wald intervals, holdout AUC, quantile table and every score to four decimals on three
  datasets, refusals included — so nothing in the computation needs a tool. But it ran 2.5–3× slower, it is
  unreadable as review material, and DuckDB 1.0 macros cannot carry it (see Rejected).

## 2. Decision

1. **The computations are table functions of assembly SQL.** `PREDICT_OUTCOME(<loadedTable>, key := …, period := …,
   outcome := …, factors := […], measure? := …, from? := …, to? := …)` and `BREAKDOWN_MEASURE(<loadedTable>, measure := …,
   period := …, by := […], base? := …, current? := …)` stand in FROM of a SELECT that reads only stored results. Their
   input is a load of this question; storing it takes `load=true` even when it comes from one group.
2. **The system expands the call; the agent never writes the method.** Before the assembly runs, each call is replaced
   by the name of a new load holding the computation's rows: every subject whose outcome is still empty (key, period,
   factors, measure, probability, expected value, a reason where the model does not know a value), or every axis value
   (base, current, change, share, status) — not the top ten the tools returned. The rest of the statement is the agent's,
   so it can filter, rank and join those rows. The computation is the one the tools ran (`FactorAnalysis`,
   `ChangeBreakdown`), unchanged.
3. **The summary rides the response and the item; a refusal is a rejection.** The response and the answer's item carry
   `computation`, one entry per call: the load's name and the computation's summary (odds ratios, references, holdout, or
   totals). The item carries it because an `AskData` answer that ran SQL has no agent text — the summary would otherwise
   never reach the orchestrator. When the computation declines, the
   statement does not run and the agent receives the reason as a rejection — self-correction input, like any other.
4. **The threshold is the substrate's.** Only loads of this question are accepted. A role column whose value is masked
   from general users (by its lineage or its name) is refused — the computed load carries those values unmasked. The
   computed load's key, period, factor and measure columns carry the source columns' lineage, so Code Mapping labels and
   masking follow them like any loaded column.
5. **The tools go.** chat's Orchestrator loses `PredictOutcome` and `BreakdownMeasure`; the data surface loses
   `PredictOutcome` (`usableFor` keeps `MakeDataResponse`). The product skill 「데이터 분석·예측」 sends both
   questions to `AskData` and keeps `Bash` for what SQL cannot do.

## 3. Why

The data agent is the one place that already knows the question, writes the extraction and passes the access gates;
computing there removes the second trip, the second threshold and the second copy of the rows. Keeping the method in
system code while letting the agent's SQL pick the table and the roles is the same split as `EXPRESSION()`: the agent
names, the system substitutes vetted text. A function in FROM returns rows, so the agent composes on the result
(top N, a join to a customer list) instead of the tool's fixed summary. What reversed t2kb6m's balance is that the
consumer-side argument cost the rows' journey, and the substrate the tools ran on was already reachable from the
agent's SQL.

## 4. Consequences

- **`federation.md`** — FED-I21 (assembly functions: input, expansion, refusals, threshold); FED-C5 names expansion as the
  one rewrite of an assembly statement; FED-A6 notes that a one-source question stores its result to compute on it.
- **`nl2sql_runtime.md`** — NR-I18: the table tools are gone; computation is lookup through `AskData`.
- **`mcp_server_forward.md`** — MSF-DC2: no `PredictOutcome`, `usableFor` names `MakeDataResponse` only; items carry
  `computation`; MSF-DC3 no longer
  names it.
- **seed** — `ExecuteSql` describes both functions; `PredictOutcome`, `BreakdownMeasure` and the "Table calculations"
  group leave `tools.yaml` (the next boot deactivates deployed rows and detaches them, since no handler runs them);
  `Bash` and the skill 「데이터 분석·예측」 point those questions at `AskData`.
- **MCP clients** — an outside client calling `PredictOutcome` gets "not available"; it asks `AskData` the question
  instead. `usableFor` no longer names it; items gain `computation` when the SQL computed.

## 5. Intended asymmetries / exceptions

- **Assembly SQL is rewritten in one way.** FED-C5 runs assembly as written; the call expansion is the exception, and the
  stored item keeps the agent's statement as its authored SQL and the expanded one as executed.
- **Only the query agent can call them.** They need `load`, which other callers (QuviBot, MCP clients) are refused; those
  callers get the computation through `AskData`.
- **Masking is judged as for a general user**, as in t2kb6m: the expansion does not know who will read the answer.
- **`BREAKDOWN_MEASURE` is not a model.** Its numbers are sums and differences the agent could write itself; it is a
  function so that the null handling, new/gone status and share follow one rule.

## Appendix

### Changelog
- **2026-10-31** — Written.
