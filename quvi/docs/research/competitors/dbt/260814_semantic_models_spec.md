# Semantic models

## Overview
- **Vendor**: dbt Labs
- **Product**: dbt Platform / dbt Semantic Layer
- **Subsystem**: metricflow
- **Doc URL**: https://docs.getdbt.com/docs/build/semantic-models
- **Captured at**: 2026-08-14
- **Topics**: semantic models, MetricFlow, entities, dimensions, measures, primary/foreign/natural keys, expr, categorical vs time dimensions, non_additive_dimension, SCD Type II

## Summary
A semantic model is MetricFlow's unit of data definition — the thing metrics are declared on top of. Its components are **entities** (keys and relationships), **dimensions** (group-by/filter attributes), and **measures** (aggregations). Every one of the three is a *named declaration with a required type*: an entity is `primary`/`unique`/`foreign`/`natural`, a dimension is `categorical` or `time`, a measure carries a required `agg`. Nothing reaches a Semantic Layer consumer without passing through one of these three declarations, which is what makes dbt's role classification **binding rather than advisory** — the property that separates this family from the LLM-era catalogs captured in the same batch.

## Snapshot context
The legacy (pre-Fusion) spec, and still the one most dbt projects run. It is superseded in place by the [latest YAML spec](260814_latest_yaml_metrics_spec.md), which moves these same declarations onto columns and deletes the measure concept — read the two together, since the *set* of declarable roles barely changes while its container changes completely. dbt MetricFlow is named in `docs/research/competitors/COMPARISONS.md` as a semantic-layer peer and in the "No metric/dimension split" claim this batch was captured to test.

## Key Insights

### The three components, and that all three are typed
> "Semantic models are the foundation for data definition in MetricFlow, which powers the Semantic Layer"

| Component | What it declares | Required |
|---|---|---|
| **Entities** | keys and relationships within the model | `name`, `type` |
| **Dimensions** | "the group by parameters for metrics" | `name`, `type` |
| **Measures** | aggregations performed on columns | `name`, `agg` |

Entity types are `primary` (one record per row, every record), `unique` (one record per row, possibly a subset, nulls allowed), `foreign` (zero/one/many, nulls allowed), and `natural` (a column or combination identifying a record by real-world data).

### Dimensions are defined by their query role, not their data
> "Dimensions are different ways to organize or look at data. They are effectively the group by parameters for metrics. For example, you might group data by things like region, country, or job title."

Two types: **categorical** — "used to group metrics by different attributes, features, or characteristics such as product type… They can refer to existing columns in your dbt model or be calculated using a SQL expression with the `expr` parameter" — and **time**, carrying `is_partition` ("to show that a dimension exists over a specific time window") and `time_granularity`. Time dimensions also support **SCD Type II** via `valid_from`/`valid_to`.

> "All dimensions require a `name`, `type`, and can optionally include an `expr` parameter. The `name` for your Dimension must be unique within the same semantic model."

### `expr` — the escape hatch that keeps physical and semantic separable
Every one of the three components takes an optional `expr`, either "an existing column in the table or… a SQL expression to create or derive a new one." So the declaration is not pinned to a bare column: an entity can be `substring(id_order FROM 2)`, a dimension can be a CASE statement, a measure can aggregate a derived expression.

```yaml
entity:
  - name: transaction
    type: primary
  - name: order
    type: foreign
    expr: id_order
  - name: user
    type: foreign
    expr: substring(id_order FROM 2)
```

### Measures — required `agg`, and the additivity guard
Supported aggregations: `sum`, `max`, `min`, `average`, `median`, `count_distinct`, `percentile`, `sum_boolean`. `agg_time_dimension` names the time field, defaulting to the model's default.

> "Measures are aggregations performed on columns in your model. They can be used as final metrics or as building blocks for more complex metrics."

`non_additive_dimension` marks measures that must not be summed over a given dimension — bank account balances, monthly recurring revenue — with `window_choice` (`min`/`max`) and `window_groupings`. It is worth separating from the classification question: additivity is a *fact about the measure*, not a role assignment — the other side of that distinction is at `docs/spec/semantic_layer.md`.

### What the page does not settle
It does not state whether an undeclared column can be grouped by or filtered on. That question is answered by the consumption surface rather than the authoring spec — see the MCP tool signatures in [dbt MCP server](260814_mcp_server_tools.md), where dimensions are retrieved **for specified metrics**.

## Practical Takeaways
- Requiring a *type* on all three component kinds is what makes the split enforceable; an untyped "here is a column, here is what it means" catalog cannot enforce anything even if it names roles.
- `expr` everywhere means the semantic name and the physical column were already decoupled in the legacy spec — the later move to column-attached annotation is a change of container, not a loss of that freedom.
- `non_additive_dimension` is the clearest case for pre-classification: the system can refuse a wrong aggregation only because it was told, at schema time, that the measure is a balance.

## Related Posts
- [YAML specification for semantic views (Snowflake)](../snowflake/260814_semantic_view_yaml_spec.md)
- [What is Modeling Definition Language (MDL)? (Wren AI)](../wrenai/260814_mdl_modeling_definition_language.md)

## Competitive read

Four vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor. This is the doc [competitors/AGENTS.md](../AGENTS.md) named as "the obvious next," captured to test the sentence at `docs/spec/semantic_layer.md` — and it splits the vendors that sentence names into two families.

(1) **⭐ The classification is binding, and that separates two vendor families.** In dbt a dimension has a required `type`, a measure has a required `agg`, and the Semantic Layer's consumption surface takes metrics plus their dimensions — not columns. The August captures of Snowflake, Databricks and Wren found classification "optional, not binding," and that generalization does not survive contact with dbt. The correct reading is **two families**: BI-lineage semantic layers (dbt, [Cube](../cube/260814_sql_api_query_rules.md), [LookML](../looker/260814_lookml_terms_and_concepts.md)) where the role is declared at schema time and enforced at query time, and LLM-era catalogs (Snowflake, Databricks, Wren) where it is optional annotation. Both readings are true of their own set, and any sentence contrasting against named vendors should say which set it means. The question this decides: whether "does not pre-classify" is a contrast with catalogs that *force* a role or with catalogs that merely *offer* one — and whether declining to represent the role at all is a third position. → `docs/spec/semantic_layer.md`.

(2) **A different question space, not a competing implementation.** dbt's answer to a question in which the same column is a filter in one sentence and the select target in the next is that you do not ask that question — you ask for a metric grouped by a dimension. A schema-time role assignment is never wrong for that question because the question space excludes the case. The question: what axis a catalog puts on an element — query role, or exposure (what the model may see) — and which question space each choice admits. → `docs/spec/semantic_layer.md`.

(3) **`non_additive_dimension` is the strongest case in the batch *for* pre-classification.** The system can refuse a wrong aggregation over a balance or MRR only because it was told, at schema time, that the measure is a balance; for those measures this is correctness, not style, and it is the cost a flexibility argument has to price. The question: whether additivity can be represented in a catalog that declines to represent role — as a fact about the value rather than a role assignment — and whether that representation is enforced or advisory. → `docs/spec/semantic_layer.md`.

(4) **`expr` on every component, and metrics compose over metrics.** A named semantic object carries a SQL body rather than a bare column reference, and derived/ratio metrics compose over other metrics freely — cross-metric composition is precisely what the top-level `metrics:` block exists to serve, and it needs a compiler to resolve the dependency graph. The question: whether a named SQL body may reference other named bodies, or is single-level, and what the resolver for the former costs. → `docs/spec/semantic_layer.md`.

_Not deferred; the whole document maps._
