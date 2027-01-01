# ya0pbu. The system does not narrow an extraction — semi-join reduction (`restrictTo`) is retired — Decision Record

> Date: 2026-11-01
> Decision: The system no longer narrows a federation extraction by the keys of an already loaded slice. `restrictTo`
>   leaves ExecuteSql, and the agent's extraction SQL runs exactly as written. The agent narrows with its own conditions
>   and aggregation; a load over the budget comes back as the existing rewrite signal.
> Rejected: keep `restrictTo` and add an execution-time fallback to the original SQL — it keeps the one place the
>   system writes grammar into the agent's statement, and every dialect difference in that wrapper becomes a doubled
>   query instead of an error; allow `restrictTo` only after a load was refused — narrows how often the wrapper runs
>   but keeps it, its dialect surface and its tool-description cost.
> 영향 도메인: federation · nl2sql_runtime

## 1. Context

ADR [0089](0089-federated-query-agent-authored-per-source-extraction.md) D6 removed the federation planner but kept
one system intervention: semi-join reduction. The agent declared "limit this column to the keys of loaded slice T",
and the system wrapped the agent's SQL as `SELECT * FROM (<original>) <alias> WHERE <alias>.<col> IN (…)`. The
discriminator was "values must round-trip from the substrate to the source, and the agent cannot copy thousands of
keys".

In an operating customer's Agent Test, one model used `restrictTo` on an Oracle source and failed three times with
ORA-00911: the wrapper alias began with an underscore, which Oracle does not accept unquoted. The alias was fixed,
but reading the wrapper showed more of the same kind: a trailing `;` or line comment in the original ends up inside
the parentheses, SQL Server rejects `ORDER BY` and `WITH` inside a derived table, duplicate or unnamed output columns
fail on several engines, and the outer column reference is unquoted while the original's may be quoted. The fallback
to the original SQL covered only building the wrapper, not running it, so each of these reached the agent as an error
in a statement it never wrote. In the same run the question only needed a year of weather (365 rows); the other model
loaded it whole and answered.

## 2. Decision

- The system does not narrow an extraction by any means. `restrictTo` is removed from the ExecuteSql schema and
  description; the wrapper and the loaded-key reader go with it.
- An ExecuteSql call that still carries `restrictTo` (an old turn replayed, a deployment skill written before this)
  runs the original SQL; the argument is ignored, not refused. Replay drops it from old turns.
- The agent narrows extractions by writing conditions and aggregation into its own SQL. A load over the budget is the
  rewrite signal it already was.

## 3. Why

0089 kept reduction on the round-trip argument, but the budget it guarded against is not a small number: it is the
substrate's measured capacity, spilling to disk. Most joins fit without narrowing, and those that do not can usually be
narrowed by a range or by aggregating at the source. What is left — a large join that only an arbitrary key set could
narrow — is the honest floor 0089 already accepts for oversized slices.

Against that, the wrapper was the only grammar the system wrote into the agent's statement, in every source's
dialect, without a dialect-level test for most of them. Its failures were invisible to self-correction, and its
presence in the tool description invited use where a plain condition sufficed. Removing it makes "the system neither
decomposes nor rewrites" true without an exception.

## 4. Consequences

- **`federation.md`** — FED-I9, FED-A8, FED-A9 and FED-A10 are retired IDs. FED-A14 records that no system-side
  narrowing exists and why. FED-I13, FED-C4, FED-I11.1 and the Out of scope list no longer name an exception.
- **`nl2sql_runtime.md`** — reading on rejects `load` only.

## Appendix

### Changelog
- **2026-11-01** — Written.
