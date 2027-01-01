# LookML terms and concepts

## Overview
- **Vendor**: Google Cloud (Looker)
- **Product**: Looker
- **Subsystem**: lookml
- **Doc URL**: https://docs.cloud.google.com/looker/docs/lookml-terms-and-concepts
- **Captured at**: 2026-08-14
- **Topics**: LookML, projects, models, Explores, views, dimensions, measures, dimension_group, filter fields, measure types, generated join logic

## Summary
LookML is the oldest of the semantic layers in this corpus, and the third named at `docs/spec/semantic_layer.md`. Its structure is projects → models → Explores → views → fields. A **view** defines fields and how they map to a table or derived table; an **Explore** is "a view that users can query… the starting point for a query"; a **model** specifies a connection and which Explores are available. Fields are typed by query role: **dimensions** are "groupable" and land in `GROUP BY`, **measures** apply SQL aggregate functions, and a smaller category of **filter fields** exists for "advanced use cases such as templated filters." Looker generates the SQL, including joins: "Looker automatically generates SQL join logic to bring in all fields correctly."

## Snapshot context
The third name in the sentence at `docs/spec/semantic_layer.md` that this batch tests, after [dbt](../dbt/260814_semantic_models_spec.md) and [Cube](../cube/260814_data_modeling_cubes_views.md). Its AI surface is captured separately in [Conversational Analytics](260814_conversational_analytics_overview.md), which matters more than usual here because Looker's assistant does not emit SQL at all.

## Key Insights

### The container hierarchy
| Term | What it is |
|---|---|
| **Project** | "a collection of files that describe the objects, database connections, and user interface elements" |
| **Model** | a customized portal to a database — specifies a connection and which Explores are available; several models can target one database |
| **Explore** | "a view that users can query. You can think of the Explore as a starting point for a query" |
| **View** | defines fields and their linkage to underlying tables or derived tables |

The Explore is the unit of exposure — the curated entry point a business user actually sees, distinct from the views that hold the definitions.

### Fields are typed by query role
> "a dimension is a groupable field and can be used to filter query results"

Dimensions appear in SQL's `GROUP BY`. Measures "employ SQL aggregate functions like `COUNT`, `SUM`, `AVG`" and are computed across multiple rows. The measure `type` list is long and includes derived-analytic forms as first-class types: `average`, `average_distinct`, `count`, `count_distinct`, `date`, `list`, `max`, `median`, `median_distinct`, `min`, `number`, `percent_of_previous`, `percent_of_total`, `percentile`, `percentile_distinct`, `running_total`, `period_over_period`, `string`, `sum`, `sum_distinct`, `yesno`.

One nuance worth recording precisely, because it cuts against a too-simple reading: **`type` on a measure is not strictly mandatory** — "A measure can only have one type, and it defaults to `string` if no type is specified." The default exists, so the binding part of LookML is not "you must state a type" but that **the field must be declared as a measure or a dimension in the first place**, and that declaration fixes which clause it can appear in.

### Not everything is a dimension or a measure
LookML also supports **filter fields**, which have "advanced use cases such as templated filters." So the taxonomy is dimension / measure / filter (plus parameters), not a strict binary — a detail worth carrying against any phrasing of the contrast as a two-way "metric vs. dimension" split, which none of the three vendors implements exactly.

### `dimension_group` — one declaration, many time dimensions
A `dimension_group` creates multiple time-related dimensions at once, generating date, time and temporal variants without declaring each separately. This is the ergonomic answer to the fact that a single timestamp column is a dozen different grouping keys.

### Looker generates the joins
> "Looker automatically generates SQL join logic to bring in all fields correctly."

When a user picks fields from several views in one Explore, join composition is Looker's job, not the user's. As with Cube, this is what makes the whole model declarative — and what makes the declarations mandatory.

## Practical Takeaways
- Separating "where fields are defined" (view) from "what a user can query" (Explore) gives multiple curated surfaces over one set of definitions, without duplicating the definitions.
- `dimension_group` is a good pattern for any catalog: the ergonomic unit of declaration is not always the queryable unit.
- Promoting `percent_of_total`, `running_total` and `period_over_period` to *types* rather than leaving them as hand-written SQL is how a 2010s-era BI layer encoded analytic intent — closer to an analysis catalog than to a schema.
- A default (`string`) on a required-looking field is a reminder to check what is actually enforced before citing a spec as strict.

## Related Posts
- [Semantic layer (ThoughtSpot)](../thoughtspot/260814_spotter_semantic_layer.md)
- [Object and Ontology system architecture (Palantir)](../palantir/260101_ontology_system_architecture.md)

## Competitive read

Four vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

(1) **A field is declared as a dimension, a measure, or a filter, and the declaration decides which clause it may occupy.** Looker composes the SQL, so it must be told. Binding, like [dbt](../dbt/260814_semantic_models_spec.md) and [Cube](../cube/260814_sql_api_query_rules.md), and unlike the LLM-era catalogs — with the caveat that it is **not a two-way split**: filter fields and parameters exist, and Cube adds segments. So what these systems require is *a declared query role* per field, of which metric-vs-dimension is the main axis. The question this decides: whether a catalog represents a per-field query role at all — where a column may appear in a statement — and how that differs from an exposure axis (what the model may see), two things easily conflated. → `docs/spec/semantic_layer.md`.

(2) **⭐ `percent_of_total`, `running_total` and `period_over_period` are declared analytic intent, as measure types.** LookML promotes analysis patterns to first-class types — and puts that intent in the *same* object as the schema definition, so it is per-field: a field is or is not a running total. The question: whether analysis intent — what to measure, the primary split, the prioritized axes — lives on the column itself or in a separate per-topic object, and whether the same element may play different analytic roles in different topics. → `docs/spec/agent_custom_context.md`, `docs/spec/semantic_layer.md`.

(3) **"Looker automatically generates SQL join logic."** The third auto-join system in the batch, after Cube and Snowflake: every declarative semantic layer in the corpus composes joins, and only the raw-SQL agents delegate them. Auto-join is not an incidental feature of these products; it is what the mandatory declarations are *for*. The question: whether a declared join is composed by the layer or offered as a hint to whatever writes the SQL. → `docs/spec/semantic_layer.md`.

(4) **An Explore is a per-audience entry point over shared view definitions.** Multiple curated surfaces over one set of definitions, without duplicating the definitions — the same pattern as Cube's views, so "should a catalog support multiple exposure sets?" now has two vendor datapoints behind it rather than one. The question: whether per-audience exposure is handled by multiple catalog facades or by one curated set with per-user shaping applied at execution time. → `docs/spec/semantic_layer.md`, `docs/spec/access_shaping.md`. _DEFER — per-audience catalog facades are a product-requirement question, which no vendor page can settle._
