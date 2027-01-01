# YAML specification for semantic views

## Overview
- **Vendor**: Snowflake
- **Product**: Snowflake (semantic views) / Cortex Analyst
- **Subsystem**: views-semantic
- **Doc URL**: https://docs.snowflake.com/en/user-guide/views-semantic/semantic-view-yaml-spec
- **Captured at**: 2026-08-14
- **Topics**: semantic view, semantic model YAML, dimensions, time dimensions, facts, metrics, synonyms, sample values, filters, relationships, custom instructions, max_staleness

## Summary
The field-by-field specification for a Snowflake **semantic view** — a *schema-level database object* holding business semantics, now "the recommended approach for defining business semantics in Snowflake" and the successor to the standalone Cortex Analyst semantic-model YAML file. A logical table declares four optional column classifications (`dimensions`, `time_dimensions`, `facts`, `metrics`) plus `filters`; the view adds `relationships`, `variables`, view-level derived `metrics`, `verified_queries`, and `module_custom_instructions` split by pipeline stage. Relationship cardinality is **inferred automatically** — no `join_type` or `relationship_type` is declared.

## Snapshot context
The catalog that [Cortex Analyst](260814_cortex_analyst_overview.md) reads at query time. Capturing this in 2026-08 caught a consolidation in progress: the older `cortex-analyst/semantic-model-spec` path now redirects here, and the doc states semantic views are the recommended form — so the Cortex-Analyst-specific YAML file is being folded into a first-class database object.

## Key Insights

### Top-level structure
```
name · description · tables[] · relationships[] · variables[] · metrics[]
verified_queries[] · custom_instructions (legacy) · module_custom_instructions{}
max_staleness · tags[]
```

### A logical table, and the four classifications
```
tables:
  - name · description
    base_table: {database, schema, table}  |  definition: <SQL>
    primary_key: {columns[]}      # 0 or 1 per table
    unique_keys[]: {columns[]}    # 0 to N per table
    dimensions[]:      name, synonyms[], description, expr, data_type,
                       cortex_search_service{}, is_enum, labels[], tags[]
    time_dimensions[]: name, synonyms[], description, expr, data_type
    facts[]:           name, synonyms[], description, access_modifier, expr,
                       data_type, labels[], tags[]
    metrics[]:         name, synonyms[], description, access_modifier, expr,
                       non_additive_dimensions[], using_relationships[], tags[]
    filters[]:         name, synonyms[], description, expr
```

**All four classifications are optional.** A logical table may carry any combination or none. The roles:
- **Dimensions** — "represent categorical attributes that provide context for analysis. They answer 'who,' 'what,' 'where,' and 'when' questions."
- **Facts** — "row-level quantitative attributes that represent specific business events or transactions"; they "typically function as 'helper' concepts within the semantic view to help construct dimensions and metrics."
- **Metrics** — aggregating expressions (`SUM`, `AVG`, `COUNT`); `non_additive_dimensions` handles measures that must not be summed across a given axis.
- **Time dimensions** — date/timestamp columns given time-specific handling.

### Relationships — cardinality is inferred, not declared
```
relationships:
  - name · left_table · right_table
    relationship_columns[]: {left_column, right_column, type: asof|range, right_range{}}
```
- **"Unlike legacy semantic models, semantic views do not require explicit `join_type` or `relationship_type` specifications. These are determined automatically."**
- "The relationship type (one-to-one, many-to-one) is automatically inferred from the data and primary key definitions."
- `type: asof` and `type: range` extend joins past equality — temporal-nearest and interval containment.
- `using_relationships` on a metric disambiguates when multiple join paths exist (marked *Preview*).

### Recall is enumerated at authoring time
- `synonyms[]` on dimensions, time dimensions, facts and metrics. Constraint: synonyms **"must be unique across all synonyms in this semantic model."**
- `sample_values` on dimensions and time dimensions — guidance is to "add any value that is likely to be referenced in the user questions."
- `cortex_search_service` binds a dimension to a search service for value lookup (replacing the deprecated `cortex_search_service_name` string).

### Two filter forms
1. **Entity-level** — mark a dimension or fact with `labels: [filter]`; the `expr` must resolve to BOOLEAN.
2. **Standalone** — a table-level `filters[]` entry with its own name/description/expr. Supported by Cortex Analyst but **not by the Snowflake semantic SQL compiler**; the doc recommends the entity-level form for broader compatibility.

### Instructions are split by pipeline stage
```
module_custom_instructions:
  sql_generation: <string>
  question_categorization: <string>
```
`custom_instructions` (a single string) is legacy and callers are told to migrate.

### Other declared limits and rules
| Item | Value |
|---|---|
| Primary keys per table | 0 or 1 |
| Unique keys per table | 0 to N |
| `max_staleness` minimum | 120 seconds (required for materializations) |
| `access_modifier` values | `public_access` (default) \| `private_access` |
| Tag references | must be fully qualified (database + schema + tag) |
| Unsetting `max_staleness` | refused while materializations exist |

## Practical Takeaways
- Snowflake offers metric/dimension classification but does **not** require it — a materially different position from a schema that forces the split.
- Join cardinality inferred from data + PK definitions removes a whole class of authoring error, at the cost of the author not being able to override it except via `using_relationships`.
- Synonyms and sample values put recall on the author: the model's ability to match a user's wording is a write-time deliverable.
- Splitting instructions into `sql_generation` and `question_categorization` treats the pipeline as having stages with different guidance needs.

## Related Posts
- [Cortex Analyst](260814_cortex_analyst_overview.md)
- [Cortex Analyst Verified Query Repository](260814_verified_query_repository.md)
- [What is Modeling Definition Language (MDL)?](../wrenai/260814_mdl_modeling_definition_language.md) — the same catalog problem, open source

## Competitive read

Five vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

(1) **All four column classifications are optional.** Snowflake declares `dimensions`, `time_dimensions`, `facts` and `metrics` — and a logical table "may carry any combination or none." Where a role *is* declared, the engine honours it: a metric aggregates, a `non_additive_dimensions` entry blocks a sum across that axis. So the accurate contrast among catalogs is not *classified vs. unclassified* but **where a classification binds** — a role that is offered and honoured when present, versus a role that is required, versus a role that is not represented at all. The same optional-vs-binding test is worth running against [dbt](../dbt/260814_semantic_models_spec.md) and [LookML](../looker/260814_lookml_terms_and_concepts.md) before any vendor is named as "pre-classifying." The question this decides: whether a catalog represents an element's role at all, and if it does, whether the declared role binds the engine or merely informs the model. → `docs/spec/semantic_layer.md`.

(2) **Recall is enumerated by the author at write time.** Synonyms "must be unique across all synonyms in this semantic model," and `sample_values` should list "any value that is likely to be referenced in the user questions" — the model's ability to match a user's wording is a write-time deliverable. The one hedge is `cortex_search_service`, a read-time value-search escape hatch bolted onto the authored axis. A falsifiable position worth tracking: whether synonym coverage holds up at catalog scale, or whether the vendor later reports coverage problems. The question: whether an author can predict at authoring time which words a future reader will search by, and where recall lives when they cannot — authored axes, or search at read time. → `docs/spec/document.md`, `docs/spec/semantic_layer_retrieval.md`.

(3) **Joins are inferred and applied by the engine.** Cardinality "is automatically inferred from the data and primary key definitions," no `join_type` or `relationship_type` is declared, and the author's only override is `using_relationships` (Preview). `asof` and `range` extend joins past equality. The trade is legible: an authoring error class is removed, and the choice of join is taken away from whatever writes the SQL. The question: whether a declared join is applied by the engine or offered as a hint, and whether the SQL writer may still write a join — including a temporal or interval one — that the catalog never anticipated. → `docs/spec/semantic_layer.md`.

(4) **Instructions are split by pipeline stage.** `module_custom_instructions: {sql_generation, question_categorization}` gives per-stage prompt guidance, and the single `custom_instructions` string is legacy with callers told to migrate — the vendor moved *away* from one string that had to mean several things. The question: whether prompt guidance is configured per stage, which stages are separately configurable, and on what axes a registered instruction is scoped. → `docs/spec/agent.md`, `docs/spec/agent_custom_context.md`.

(5) **`max_staleness ≥ 120s` is the cost of materialization.** A semantic view can materialize, so it must define a staleness contract, and the parameter cannot be unset while materializations exist. A staleness parameter is a thing a system only needs once the derived view is canonical. The question: whether a derived catalog is a canonical store with an observable stale window, or a regenerable projection whose freshness is checked at read time. → `docs/spec/document.md`.
