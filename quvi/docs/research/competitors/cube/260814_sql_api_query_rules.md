# SQL API — query format and member rules

## Overview
- **Vendor**: Cube Dev
- **Product**: Cube Cloud / Cube Core (open source)
- **Subsystem**: sql-api
- **Doc URL**: https://docs.cube.dev/reference/core-data-apis/sql-api/query-format
- **Captured at**: 2026-12-30 (first captured 2026-08-14; the vendor rewrote the page on 2026-12-28 in `abb64e191`, `#14794`, and the live page matches the source)
- **Topics**: SQL API, Semantic SQL, MEASURE function, Postgres wire protocol, ungrouped queries, GROUP BY rules, modeled members as columns, checkSqlAuth, row-level security

## Summary
The doc that settles whether Cube's measure/dimension split is binding: it is. Over a Postgres-compatible wire protocol, each cube and view "is a table. Its dimensions, measures and segments are columns" — and **only** those. In a query with `GROUP BY`, every dimension must be grouped and every measure aggregated, via the type-agnostic `MEASURE()` or a function that matches the measure's type. A selected column that is neither fails with `Expression … could not be resolved from available columns`. A query with no `GROUP BY`, `DISTINCT` or aggregate function is *ungrouped*: it returns one row per row of the underlying table, and there a measure is selected as a plain column. This is the same SQL surface Cube's AI agents query.

## Snapshot context
The enforcement counterpart to [data modeling](260814_data_modeling_cubes_views.md), and the interface [Cube's MCP server](260814_mcp_server.md) hands to agents via `run_query`. Cube markets this dialect as **Semantic SQL** — "a Postgres-compatible interface that extends SQL with the `MEASURE` function" — positioned as giving agents "flexibility on a stable foundation."

## Key Insights

### ⭐ Only modeled members are addressable
> "Each cube and view in your data model is a table. Its dimensions, measures and segments are columns."

There is no passthrough to the warehouse: a column that exists in the physical table but was never declared as a measure or dimension is not a column here. The data model is not a *recommended* view of the warehouse — over this API it is the entire addressable surface.

### `MEASURE()` and the aggregation rules
The page says to wrap a measure in `MEASURE`, which "works with measures of every type, and aggregates each one as your data model defines it." For BI tools that cannot send it, the alternative is the aggregate function that **matches the measure's declared type** — so the declaration is load-bearing even in the escape hatch.

The rules, stated as ordinary SQL consistency but enforced against declared roles:
- "Aggregate every measure, and group by every dimension." A selected column that is neither grouped nor aggregated fails with `Expression … could not be resolved from available columns`.
- The rule holds for grouped queries. In an ungrouped query measures are plain columns, "each has the value for that one row", and an outer query that applies `MEASURE` still gets the right total, because Cube calculates the measure at the first `GROUP BY` above the ungrouped subquery.
- **A mismatched aggregate does not always fail.** Most mismatches, such as `MAX` on a `count` measure, fail with `Measure aggregation type doesn't match`, a check that `CUBESQL_DISABLE_STRICT_AGG_TYPE_MATCH` turns off. But on a `sum`, `avg`, `min` or `max` measure another of those four functions *replaces* the measure's aggregation, and on a `number` measure grouped by an expression a function other than `MEASURE` "returns a wrong value with no error."
- The page has no sentence on using a measure as a grouping column.

The consequence is worth stating in one line: **in a grouped query, the role you assigned at modeling time determines whether the member is grouped or aggregated.** That is fixed by its schema, not by the question.

### Postgres wire compatibility is the distribution strategy
> "With the SQL API, you query the cubes and views in your data model from BI tools, notebooks and any other application that connects to PostgreSQL."

Cube gets every Postgres-speaking BI tool, driver and LLM-with-a-SQL-tool for free, while keeping the semantic model as the only thing behind the socket.

### Governance rides on the same connection
Authentication is handled by `checkSqlAuth`, with `canSwitchSqlUser` and `CUBEJS_SQL_SUPER_USER` for custom setups. Cube's platform framing is that "every query passes through the semantic layer runtime, where it's validated against the data model and has access policies applied deterministically before reaching the warehouse," and that queries respect "the same permissions as the rest of Cube, including row-level security."

## Practical Takeaways
- Speaking an existing wire protocol rather than inventing an API is a powerful adoption lever — and it costs nothing semantically here, because the dialect narrows what SQL *means* without changing what SQL *is*.
- "Looks like SQL, is actually a semantic query" is a genuine third position between a composer's structured query and a raw-SQL agent — an LLM writes familiar syntax while the runtime still refuses anything outside the model.
- Enforcing the role at the SQL layer turns most misuse into a query error rather than a wrong answer. The vendor documents where it does not: a non-matching aggregate on a `number` measure grouped by an expression returns a wrong value silently.
- Any design that validates and applies policy *between* the query and the warehouse gets deterministic governance; a design that hands SQL straight to the warehouse must place that control elsewhere.

## Related Posts
- [Semantic layer (ThoughtSpot)](../thoughtspot/260814_spotter_semantic_layer.md)
- [Cortex Analyst overview (Snowflake)](../snowflake/260814_cortex_analyst_overview.md)

## Competitive read

The batch's cleanest evidence that a metric/dimension split can be *binding* — and a third architecture between composer and raw-SQL agent. Four vendor positions, each with the section that holds the other side; nothing about the other side is stated here.

(1) **⭐ Binding, provably.** [competitors/AGENTS.md](../AGENTS.md) records the 2026-08-14 finding that Snowflake, Databricks and Wren all offer classification as "optional, not binding." Cube refutes that as a generalization at the level of an error message: in a grouped query an unaggregated measure fails with `Expression … could not be resolved from available columns`, and there is no undeclared column to fall back to. The bind has stated edges: an ungrouped query reads a measure as a plain column, the check that an aggregate matches the measure's type can be switched off, and one kind of mismatch returns a wrong value without an error. So the field holds two families — vendors where a declared role binds, and vendors where it is offered — and a sentence that names pre-classifying vendors has to say which family each belongs to. The question: which vendors bind a declared role, and which merely offer one. → `docs/spec/semantic_layer.md`.

(2) **⭐ A third architecture: the constrained-SQL agent.** Cube's agent writes **SQL text** — so it keeps the surface every party can already read: the generating model, an agent adjudicating a failure, the customer's operator curating and debugging — but that SQL is parsed against a semantic model that rejects anything unmodeled before the warehouse is touched. Neither composer nor raw-SQL agent. Read with the [Wren read](../wrenai/260814_mdl_modeling_definition_language.md), which reached the same place from the expansion side, the axis is not composer-vs-raw-SQL but **how much the pre-execution gate refuses** — Cube's gate refuses anything outside the modeled vocabulary, Wren's expands. The question: what a pre-execution gate on agent-written SQL refuses — unresolved references and unshaped permissions only, or every member outside a modeled vocabulary. → `docs/spec/nl2sql_runtime.md`.

(3) **No escape hatch: only modeled members are addressable.** A Cube consumer facing an unmodeled question is blocked until someone edits the model — the closed vocabulary applied to *everything*, columns and metrics alike. What that trades is coverage of unanticipated questions, bought with an operator having to curate before the answer exists. The question: which element kinds an agent can route around in raw SQL when the catalog misses one, and which are hidden from the SQL itself once hidden from the agent. → `docs/spec/semantic_layer_retrieval.md`.

(4) **The Postgres wire surface.** Cube reaches every Postgres-speaking client by implementing a protocol rather than an API — BI tools querying the model, versus an agent asking a question in natural language. _DEFER — the subject is a wire-protocol surface for BI clients, which no product spec (`docs/spec/`) covers._ The one thing that transfers is the observation that protocol compatibility, not API design, was Cube's distribution decision; the nearest section on the outward surface is `docs/spec/mcp_server_forward.md`.
