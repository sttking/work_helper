# n08x34. Semantic Tables from DDL stay Unverified until import-from-db sees them — Decision Record

> Date: 2026-11-20
> Decision: when import-from-db cannot reach the DB yet (a first install with a connection problem), an operator may
>   create Semantic Tables from pasted CREATE TABLE DDL. Only names, columns, types and comments are read. Each such
>   Semantic Table is Unverified until import-from-db finds its Physical Table, which then adopts the DB's names and types
>   and clears the mark. A merge whose new main would hold an Unverified Semantic Table is refused.
> Rejected: a semantic table defined by a SQL body (a "virtual table") — it is data virtualization: the Semantic Layer
>   would become a view engine with its own definition language, and the rows, grain and calculations it reshapes would be
>   hidden from the agent, which then writes SQL over a name whose meaning it cannot see; a semantic column defined by an
>   expression (a "virtual column") — the same hiding at the value level, where an Expression already exists as the
>   snippet whose body the agent sees and can adapt; "the customer's DBA can make a view instead" as the fallback — quvi
>   asks no change of the customer DB, so a view is not an alternative it offers; telling a provisional table apart from an
>   invented one at input — a CREATE TABLE says nothing about whether the table exists, so only the DB can tell, and the
>   distinction is made by lifecycle (verified, or never reaching main) instead.
> 영향 도메인: semantic_layer, sl_version, ui_glossary

## 1. Context

Issue #4018 asked whether a semantic schema should hold definitions with no physical target: a semantic column defined
by an expression, and a semantic table defined by SQL. Its stated reasons were customers whose DBA cannot make views, and
sparing the agent the `EXPRESSION()` call rule.

Discussion rejected both shapes and both reasons. quvi leaves the customer DB as it is and closes the gap between the
physical schema and business meaning in the Semantic Layer, by descriptions and Expressions the agent can read. A body
the system expands before execution is the opposite: an abstraction the agent cannot see through.

A different need came out of it. On a first install the table specification often arrives before the JDBC connection
works. The operator wants to build the Semantic Layer now and test what the agent is given (table selection, retrieval,
SQL drafts), not wait for the network. Until now a semantic column could only come from import-from-db (SL-I56): JSON
import refuses tables that only the payload has, and manual creation makes a table row without columns.

## 2. Decision

- DDL import reads CREATE TABLE (and COMMENT ON) only. A view, CREATE TABLE … AS SELECT, a table without a column list,
  a table or column defined twice refuse the whole import. Other statements are skipped and counted.
- What DDL import creates is the physical axis of a real table, written from a document instead of the DB: SL-I56 gains
  that one exception, bounded by the Unverified state.
- import-from-db verifies: it overwrites the DDL's physical spelling and types with the DB's, adds DB-only columns,
  deprecates DDL-only columns, and clears Unverified. Nothing else clears it.
- A merge (whole, partial, the first-import installation flow) is refused when the new main would hold an Unverified
  Semantic Table. The PR review shows the same as a blocker.
- To the agent an Unverified Semantic Table is an ordinary table. Nothing is hidden from it.
- The state is kept in text_store, not a new column, so the feature can be withdrawn without a schema change while real
  installs show whether it is used.

## 3. Why

The name of the state was the first choice. "Virtual table" is the common word, but in databases it means a view, the
rejected shape. "Unverified" names what is true: the physical axis has not been checked against the DB.

The merge refusal is what keeps the exception small. Without it an Unverified table could sit on main for good, and the
pasted DDL of a table that never existed would harden into a feature, a "virtual table" with no body that fails at query
time. With it every Unverified table either becomes an ordinary one or stays on a Branch.

Refusing a partial import keeps the operator able to say where the specification and the Semantic Layer differ.

## 4. Consequences

- **`semantic_layer.md`** — the Unverified state and the verify and mark actions in Vocabulary; SL-I56 gains the
  exception; SL-I70 (what DDL import takes and refuses), SL-I71 (import-from-db verifies), SL-I72 (main holds no
  Unverified Semantic Table); SL-C11 gains the screens; Out of scope names definitions with a body.
- **`sl_version.md`** — SV-I13 points to SL-I72 among the conditions a merge must meet.
- **`ui_glossary.md`** — `Unverified`.

## Appendix

### Changelog
- **2026-11-20** — Written.
