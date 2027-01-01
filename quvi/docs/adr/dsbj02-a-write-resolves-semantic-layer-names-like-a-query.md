# dsbj02. A write resolves Semantic Layer names like a query does — Decision Record

> Date: 2026-12-06
> Decision: A statement that is not read-only goes through resolve names. A semantic table or column name becomes its
>   physical name, and a physical table name is qualified with its database and schema. A name the Semantic Layer does
>   not have (a table or column the statement creates) runs as written, in the DB Source's default schema (DB-C7). A
>   write that calls `EXPRESSION()` is refused. A schema-less name that matches two tables is refused, as in a query.
> Rejected: physical names only (ADR ettnq4 §2 point 7) — the agent writes the names GetTableSchema showed it, and a
>   physical name was then run unqualified, on the connection account's schema; qualifying with the default schema
>   only (#9417) — it fixes the schema but still refuses or misses semantic names an agent writes for tables that
>   exist; expanding `EXPRESSION()` in a write — an Expression is computed, so it cannot be written to, and its body
>   in a condition can be written out by the agent.
> 관계: Partially supersedes ADR [ettnq4](ettnq4-a-statement-that-is-not-read-only-runs-once-a-person-approves-it.md) —
>   its rejection of "resolving Semantic Layer names in a write" and the "physical names only" part of §2 point 7.
> 영향 도메인: sql_execution · query_breakdown · semantic_layer · db_connection

## 1. Context

ADR ettnq4 let a statement that is not read-only run once a person approves it, and limited it to physical names. It
gave two reasons: a definition names tables the Semantic Layer does not have, and a write needs the exact physical
target. Its first server test (2026-12-06, a CUBRID DB Source, #9408) failed. `UPDATE statistic_item …` was approved,
ran on the connection account's schema and failed with "Unknown class", while the SELECT of the same table had run on
the DB Source's default schema. The SELECT worked because resolve names qualified the table. The write skipped resolve
names because a statement in physical names is Physical SQL (SX-I2).

## 2. Decision

1. **A write goes through resolve names.** It turns semantic table and semantic column names into physical names, and
   qualifies physical table names with their database and schema, as SL-I2 does for a query. A SET target and an
   INSERT column list belong to the table the statement writes. A same-named column of a table it only reads does not
   compete for them.
2. **A name the Semantic Layer does not have runs as written.** That covers a table a CREATE names and a column an ALTER
   adds. Where the session does not start in the DB Source's default schema, that schema is put in front of it (DB-C7).
   Semantic names and new names may sit in one statement. That is the ordinary shape of a write, such as an INSERT
   into a new table from an existing one, and it is not refused.
3. **What cannot be written is refused.** A write that calls `EXPRESSION()` is refused. An Expression is computed, not
   a column, so nothing can be written to it. A schema-less name that matches two tables of the source is refused as
   in a query (SL-I2 row 1), because guessing would write the wrong table with no error.
4. **The person approves the resolved names.** The Query Breakdown reads the resolved statement, so its target is the
   qualified physical table that runs.

## 3. Why

The agent learns table and column names from GetTableSchema. Asking it to rewrite them into physical names for a write
only adds a step it can get wrong. The physical name it does write still needed the schema that resolve names would
have added. Both of ettnq4's reasons fall to the same rule. Names the Semantic Layer does not have are left as written,
so a definition still works. Resolving a name gives the exact physical target, and the person sees that target before
approving. Qualifying with the default schema alone (#9417) fixed the reported failure, but a write in semantic names
would still fail at the engine.

## 4. Consequences

- **`sql_execution.md`** — SX-C6 row 2 refuses only a write that calls `EXPRESSION()` or names a table ambiguously.
  Its post-processing is substitute formats, resolve names, then qualify (DB-C7). SX-I2 gains a write exception: a
  write is resolved whatever its vocabulary.
- **`query_breakdown.md`** — QB-C12's target is the resolved, qualified name.
- **`semantic_layer.md`** — SL-I2 applies to a write's table, column, SET and INSERT-column positions.
- **`db_connection.md`** — DB-C7 qualifies a name a write creates.

## Appendix

### Changelog
- **2026-12-06** — Written (#9408).
