# r70v55. There is no DRY_RUN option — Decision Record

> Date: 2026-11-14
> Decision: `sqlExecutionOption` has two values, `NO_EXECUTION` and `EXECUTE`. `DRY_RUN` (validate the SQL on the
>   target DB without running it) is removed; a request that carries it is refused as an unknown value.
> Rejected: keeping `DRY_RUN` and fixing it — no caller has ever used it and none is expected, so the fixes below
>   would maintain a path nobody takes.
> 영향 도메인: nl2sql_runtime · access_shaping · proxy · sql_execution · trace · code_mapping
> Relation: partially supersedes ADR [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md) decision 3 (three values).

## 1. Context

`DRY_RUN` was meant for a caller that can reach the DB but wants to avoid the cost of running: quvi writes the SQL,
asks the DB to compile it (JDBC prepare; BigQuery's dry-run flag) and returns no rows. In practice:

- No caller has used it. The chat and MCP paths always run `EXECUTE` (the session path ignores the request value),
  and outside integrations use `EXECUTE` or `NO_EXECUTION`.
- It validated a different statement from the one that would run: Access Rules were not applied under it, only the
  relation form.
- On a PROXY DB Source the validation was a no-op that always passed.
- Whether a JDBC prepare reaches the server at all depends on the driver, and that was never verified.

## 2. Decision

1. `sqlExecutionOption` is `NO_EXECUTION` or `EXECUTE`; empty means `EXECUTE`.
2. A request carrying `DRY_RUN` is refused with 400 like any other unknown value. A stored turn that kept `DRY_RUN`
   reads as no kept value, so it resumes as `EXECUTE`.
3. The DB-side validation path goes with it: the JDBC prepare check, the BigQuery dry-run call, the PROXY no-op
   validate, and the "relation form only" shaping that existed for this option.
4. Old run records keep the skip reason `dry_run`; the Trace screen's label dictionary still reads it.

## 3. Consequences

- `nl2sql_runtime.md` NR-C6 lists two options; NR-C3 and NR-C10 lose their `DRY_RUN` rows; NR-I4, NR-C16 and NR-A5
  drop the name.
- `access_shaping.md` AS-A2: shaping applies under every execution option.
- `proxy.md` PX-C14 (PROXY dry-run validate is a no-op) is removed; its ID stays unused.
- `sql_execution.md` SX-A4 covers schema lookup only.
