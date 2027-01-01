# bvyksr. The DB browser editor goes through the Query Guard gate — Decision Record

> Date: 2026-11-14
> Decision: a SQL a person types in the DB browser editor (run and export) is judged by Query Guard against the DB Source
> it runs on, like every other path to a customer DB (YJ-Q029). This reverses the last bullet of ADR sahp8k §2.
> Rejected: keep the editor outside the gate because a person wrote the statement — who wrote it does not change what it
> does to the operating DB, and the row cap bounds only the rows returned, not how long the DB is held.
> 영향 도메인: query_guard_and_predict_timeout

## 1. Context

ADR sahp8k put every agent-written SQL outside the query agent on one path with the Query Guard gate, and left the DB
browser editor outside the gate: what a person types there is their own act. YJ-Q029 names no such exception — its only
exceptions are substrate DuckDB assembly and document function statements — so the spec and that ADR disagreed, and the
editor stayed the one path to a customer DB with no judgment.

## 2. Decision

- The editor's run and export are judged against the DB Source the statement runs on, after shaping and the row cap,
  with the same judgment and measurement rule every other caller shares. A blocking judgment keeps the statement off the
  customer DB and returns the reason to the person.
- The rest of ADR sahp8k stands.

## 3. Why

The gate guards the operating DB against stalling under a heavy query; that harm does not depend on whether a person or
an agent wrote the statement. A person in the editor can write the heaviest statements of all, and the row cap the
editor applies limits only what comes back.

## 4. Consequences

- **`query_guard_and_predict_timeout.md`** — YJ-Q029 lists the DB browser editor among the paths it covers.
