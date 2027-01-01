# Data modeling — cubes, views, measures, dimensions

## Overview
- **Vendor**: Cube Dev
- **Product**: Cube Cloud / Cube Core (open source)
- **Subsystem**: data-modeling
- **Doc URL**: https://docs.cube.dev/docs/data-modeling/overview
- **Captured at**: 2026-08-14
- **Topics**: cubes, views, measures, dimensions, calculated measures, filtered measures, primary_key, subquery dimensions, code-first, dataset-centric modeling, generated SQL

## Summary
Cube's data model has two containers and two member kinds. **Cubes** map roughly one-to-one onto tables and hold the members; **views** "sit on top of cubes and create a facade of your whole data model, with which data consumers can interact," carrying governance and exposure control. Members are **measures** ("quantitative data") and **dimensions** ("categorical data… the fields you group by and filter on"), and each requires a declared `type` — a measure's aggregation, a dimension's data type. Everything is version-controlled code (YAML or JavaScript), and Cube generates the SQL: measures become aggregates, dimensions become the `GROUP BY`.

## Snapshot context
The authoring half of Cube; the enforcement half — what a consumer may actually ask for — is in [SQL API query rules](260814_sql_api_query_rules.md), and the agent surface is [MCP server](260814_mcp_server.md). Cube is one of the three vendors — with [dbt](../dbt/260814_semantic_models_spec.md) and [LookML](../looker/260814_lookml_terms_and_concepts.md) — this batch was captured to test against `docs/spec/semantic_layer.md`.

## Key Insights

### The four pillars, as Cube states them
1. **Code-first** — "data models, configurations, and access policies managed as version-controlled code"
2. **Data modeling** — a dataset-centric approach using cubes (business entities) and views (curated datasets)
3. **Access control** — policies applied uniformly across all consumers (agents, BI tools, applications)
4. **Caching** — pre-aggregations and Cube Store

The framing that matters: Cube Core is "an open-source semantic layer that centralizes metric definitions, joins, access rules, and caching" **upstream of** every BI tool, application, and AI agent. The semantic layer is positioned as a chokepoint, not a library.

### Measures and dimensions are structurally distinct member types
> "While dimensions describe attributes of individual rows, measures compute values across rows — sums, counts, averages, and other aggregations"

> "Dimensions are attributes that describe individual rows of data — the fields you group by and filter on, such as status, city, or created_at."

A dimension requires `sql` (column or expression) and `type` (`time` / `string` / `number` / `boolean`, mapped from the SQL data type). A measure requires `type` (the aggregation — `count`, `sum`, `avg`, `number`, `rank`, …) and `sql` for all types except `count`. **The role is not inferred from the column's data type** — a numeric column is not a measure until declared one.

### Generated SQL, and why the split is not decorative
```
count (on users.id)          →  SELECT COUNT(id) AS count FROM users;
+ city dimension             →  SELECT city, COUNT(id) AS count FROM users GROUP BY 1;
```
The member's declared role *is* its position in the generated statement. A filtered measure compiles the filter into the aggregate rather than the WHERE clause:
```sql
SELECT COUNT(CASE WHEN (users.paying = 'true') THEN users.id END) AS paying_count FROM users
```
And a calculated measure composes over other measures:
```sql
SELECT 1.0 * COUNT(CASE WHEN (users.paying = 'true') THEN users.id END) / COUNT(users.id) AS paying_percentage FROM users
```

> "We don't need to write SQL queries for every question, since the data model allows building well-organized and reusable SQL."

### `primary_key` is a correctness requirement, not metadata
Every cube participating in joins should declare a `primary_key` dimension; without it, joins duplicate rows and aggregates over-count. Composite keys are built by concatenating columns in a SQL expression. Cube generates join SQL automatically, so the key is what makes the generated fan-out safe.

### Subquery dimensions — aggregate-as-attribute
A dimension with `sub_query: true` references a *measure* from another cube, turning an aggregate into a per-row value (e.g. per-customer order count, then averaged). This is the model admitting that the measure/dimension boundary is not intrinsic: the same computed quantity is a measure in one query and a grouping attribute in another, and Cube handles it by requiring you to declare a second object with the other role.

## Practical Takeaways
- Requiring a declared `type` on both member kinds — and refusing to infer role from the SQL data type — is what makes generated SQL deterministic.
- Views-as-facade separates "what exists" from "what a given consumer sees," which is a cleaner split than hiding fields on the base object.
- `primary_key`-for-joins is a real hazard that any auto-join system must handle; a hint-based join model sidesteps it by never auto-joining.
- Subquery dimensions are the visible seam where the measure/dimension dichotomy leaks — worth citing whenever the dichotomy is argued as natural.

## Related Posts
- [What is Modeling Definition Language (MDL)? (Wren AI)](../wrenai/260814_mdl_modeling_definition_language.md)
- [YAML specification for semantic views (Snowflake)](../snowflake/260814_semantic_view_yaml_spec.md)

## Competitive read

The purest form of a binding metric/dimension split, and the doc that makes the *reason* for the split legible rather than arbitrary. Four vendor positions, each with the section that holds the other side; nothing about the other side is stated here.

(1) **⭐ The split is what lets Cube generate SQL at all: a member's declared role *is* its position in the generated statement.** Not classification for its own sake — a measure becomes the aggregate, a dimension becomes the `GROUP BY`, and neither can be placed until its role is declared, which is why "the role is not inferred from the column's data type." **The split is a consequence of composing.** The question this decides: whether a member's clause position must be fixed before any question arrives — which is a question about who writes the SQL, not about modeling taste. → `docs/spec/semantic_layer.md`, `docs/research/competitors/COMPARISONS.md`.

(2) **Subquery dimensions are the escape hatch the split needs.** Cube needs `sub_query: true` because a per-customer order count is a measure when computed and a dimension when grouped by — the same quantity, two roles, two declared objects. It is the best available answer to "isn't the metric/dimension split just obviously correct?": a vendor that enforces it has had to build a way out for the case where it isn't. The question: whether one computed quantity is represented once and placed by the question, or declared once per role it can play. → `docs/spec/semantic_layer.md`.

(3) **Views-as-facade: exposure is a property of a view, layered over cubes that hold everything.** Cube can ship several views over one cube for different audiences, so "what exists" and "what a given consumer sees" are separate objects. The question: whether exposure is a property of the element itself (one exposed set per catalog) or of a facade (many per model), and whether per-audience narrowing is done at curation time or applied at execution time. → `docs/spec/semantic_layer.md`, `docs/spec/access_shaping.md`.

(4) **`primary_key`-for-joins is the correctness machinery an auto-joining engine must carry.** Cube generates join SQL itself, so without a declared key its joins fan out and aggregates over-count; the key is what makes engine-composed joins safe. The question: whether a join is composed by an engine (and so needs a key to be safe) or offered as a hint the SQL author may take — and where the fan-out failure lands in each case, a silent systematic error or a wrong statement that a gold-SQL comparison can catch. → `docs/spec/semantic_layer.md`, `docs/spec/sql_eval.md`.
