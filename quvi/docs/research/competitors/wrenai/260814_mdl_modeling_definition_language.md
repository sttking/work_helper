# What is Modeling Definition Language (MDL)?

## Overview
- **Vendor**: Wren AI
- **Product**: Wren AI OSS
- **Subsystem**: mdl
- **Doc URL**: https://docs.getwren.ai/oss/concepts/what_is_mdl
- **Captured at**: 2026-08-14
- **Topics**: MDL, semantic contract, models, relationships, calculated fields, views, cubes, YAML compilation, mdl.json manifest, grounding

## Summary
MDL is Wren AI's semantic catalog: version-controlled YAML that compiles into an engine-ready `target/mdl.json` manifest and is expanded into executable SQL by a Rust semantic engine. It defines **models, columns, relationships, calculated fields, views, and cubes**, with cubes carrying the measure/dimension/time-dimension/hierarchy vocabulary. The document is notably unhyped about what a catalog buys: **"Text-to-SQL does not become reliable because one metadata field is present or one prompt is clever"** and **"The result is not magic accuracy. It is better grounding."**

## Snapshot context
The open-source counterpart to [Snowflake's semantic view spec](../snowflake/260814_semantic_view_yaml_spec.md) and the catalog referenced as "Wren MDL" in `docs/research/competitors/COMPARISONS.md`. [Architecture](260814_architecture.md) covers the runtime that consumes it.

## Key Insights

### What MDL is
> **"MDL is the semantic contract at the center of Wren AI"** — it tells "agents, applications, and humans what business data means: which datasets exist, which fields are exposed, how entities relate, which calculations are reusable, and which query-shaped objects should be treated as stable interfaces."

> **"MDL is not just documentation. It is the agreement between your data team, your agents, and your query engine."**

> "Warehouses are optimized for systems that store data, not for people and agents trying to reason about the business."

### The object types
| Object | What it holds |
|---|---|
| **Models** | logical datasets backed by a physical table or a SQL statement |
| **Columns** | exposed fields, renamed fields, expressions, primary keys, calculated fields |
| **Relationships** | reusable join logic between models |
| **Calculated fields** | business logic defined once and reused |
| **Views** | named SQL statements acting as stable virtual tables |
| **Cubes** | structured aggregation objects carrying **measures, dimensions, time dimensions and hierarchies** |

Classification into measures vs. dimensions exists **only inside cubes**; models and columns carry no such required split.

### Files, compilation, and separation
- "A Wren project stores these definitions as readable YAML and compiles them into an engine-ready `target/mdl.json` manifest."
- MDL "defines models, relationships, calculated fields, views, and agent-oriented metadata in files you can read, review, version, and fork."
- **Connection profiles live outside the project** (environment-specific), while models/views/relationships/cubes are version-controlled project files, and `target/mdl.json` is derived.

### How MDL becomes SQL
> "When a query references modeled objects, Wren AI expands those models, relationships, calculated fields, and views into executable SQL for the target data source. **The Rust semantic engine is the source of truth for how MDL semantics map to SQL.**"

### The stated value, hedged
> "MDL narrows that space" — the room an agent has to pattern-match and guess.
>
> **"The result is not magic accuracy. It is better grounding."**

### Constraints
MDL objects must align with warehouse structure; fields can be hidden or withheld from exposure; canonical sources must be identified; business rules require documentation. No numeric limits are stated.

## Practical Takeaways
- Treating the catalog as version-controlled, reviewable, forkable source files — rather than as rows in an application database — makes semantics a code-review artifact.
- Separating connection profiles from the semantic project is what allows one catalog to be promoted across environments.
- Expanding relationships and calculated fields at query time is a composer, but a narrow one: the agent still writes SQL, against logical objects — and a relationship reaches the agent's query only through a calculated column a modeler declared on it (see the 2026-10-03 note under read (1)).
- The honesty of "not magic accuracy… better grounding" is a useful calibration against vendor pages claiming hallucination elimination.

## Related Posts
- [Architecture](260814_architecture.md)
- [YAML specification for semantic views](../snowflake/260814_semantic_view_yaml_spec.md)
- [Semantic layer](../thoughtspot/260814_spotter_semantic_layer.md)

## Competitive read

Five vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

A design that lands in the *middle* of the composer argument — between [ThoughtSpot's full composer](../thoughtspot/260814_spotter_semantic_layer.md) and a bare raw-SQL agent.

(1) **⭐ The agent writes SQL against MDL objects, and the Rust engine expands models, relationships, calculated fields and views into executable SQL.** Joins and calculated fields are expanded on the agent's behalf, so *some* expansion is evidently compatible with an agent that still writes SQL — which makes Wren the useful middle datapoint. The question this decides: how much the engine expands for the agent (names only, joins, calculated fields, views), whether a declared join is an applied rule or a hint the agent inlines itself, and therefore where the line sits rather than whether one exists. → `docs/spec/nl2sql_runtime.md`, `docs/spec/semantic_layer.md`.

> **Narrowed 2026-10-03, from the repo** (`WrenAI` @ `2cc843fd`; `#2760`, *"stop claiming relationship handles are queryable directly"*). The guide used to say relationship columns let *"agents write `orders.customer.first_name` without manual joins"*; it now says they let *"calculated fields pull values from related models without manual joins."* The reference states why: *"Traversing a handle directly in a query is not supported yet. `SELECT orders.customer.first_name FROM orders` fails to plan with `Schema error: No field named orders.customer.first_name`, because relationship columns are excluded from the schema a model registers with the engine"* (tracked in `#2688`). So the engine expands a declared join **only where a modeler has already written a calculated column that traverses it**; for any other join the agent's SQL needs, the agent writes the `JOIN` itself. This answers the read's question on the vendor's side — a declared relationship is an applied rule for pre-declared calculated columns and cannot be traversed in the agent's own statement.

(2) **Catalog-as-source-files.** MDL is reviewable, forkable YAML compiled to a derived manifest, so Wren gets ordinary code review, diffing and forking for free. The question: whether the catalog is files in a repository or versioned rows inside the product, and what a branch/PR model built without real files must give that plain Git does not — "why not just use files?" is the question such a model has to keep answering, and this is the concrete comparison. → `docs/spec/sl_version.md`.

(3) **Connection profiles live outside the project.** Environment-specific coordinates are kept apart from the version-controlled semantic files, which is what lets one catalog be promoted across environments: the meaning is portable, the coordinates are not. The question: whether the semantic graph hangs under a connection or beside it, and what survives when a connection is removed or deactivated. → `docs/spec/db_connection.md`, `docs/spec/universe.md`.

(4) **Classification only inside cubes — a third datapoint.** Wren's models and columns carry no required measure/dimension split; the vocabulary appears only in optional cube objects. Together with [Snowflake](../snowflake/260814_semantic_view_yaml_spec.md) (four optional classifications) and [Databricks](../databricks/260814_genie_curation_best_practices.md) (metric views encouraged, not required), that is three named competitors where pre-classification is **available but not binding** — the distinction between a role that exists and a role that binds. The question: whether a product declines to *bind* a declared role or declines to *represent* it at all, so that it cannot be honoured even when an author wants it. → `docs/spec/semantic_layer.md`.

(5) **Borrow the hedge.** "Text-to-SQL does not become reliable because one metadata field is present or one prompt is clever" and "not magic accuracy… better grounding" are a register worth citing the next time a semantic-layer claim needs sizing honestly. The question: whether a product's own correctness premises are written in the same register — recorded as hypotheses that may still be unmet rather than as delivered guarantees. → `docs/spec/query_guard_and_predict_timeout.md`.
