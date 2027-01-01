# Migrate to the latest YAML spec

## Overview
- **Vendor**: dbt Labs
- **Product**: dbt Platform / dbt Fusion / dbt Core v1.12
- **Subsystem**: metricflow
- **Doc URL**: https://docs.getdbt.com/docs/build/latest-metrics-spec
- **Captured at**: 2026-08-14
- **Topics**: latest YAML spec, column-attached semantics, measures deprecated, simple metrics, semantic_model under models, agg_time_dimension, type_params deprecation, dbt-autofix, cross-project refs

## Summary
dbt is rewriting how semantics are declared, and the change is structural rather than cosmetic. **Semantic annotations move onto the physical model's columns** — one column, one semantic definition — the `semantic_models:` top-level resource is folded under `models:`, **measures are deleted as a concept** and replaced by simple metrics, and `type_params` is flattened into direct metric keys. The stated goal is "an open standard for defining metrics and dimensions that works across multiple platforms." Migration is mechanical (`dbt-autofix deprecations --semantic-layer`), with one named regression: cross-project refs are not supported in the new spec.

## Snapshot context
Supersedes the [legacy semantic-model spec](260814_semantic_models_spec.md) captured alongside it. Availability is stated as dbt platform (Latest release track), the dbt Fusion engine, and dbt Core v1.12 — so at capture time both specs are live in the field and the legacy one is not yet removed.

## Key Insights

### ⭐ Semantics attach to columns, 1:1
> "Entities and dimensions are defined directly under columns, creating a 1:1 relationship between the physical columns and their semantic definitions."

```yaml
models:
  - name: orders
    semantic_model:
      enabled: true
    agg_time_dimension: ordered_at
    columns:
      - name: order_id
        entity: { type: primary, name: order }
      - name: ordered_at
        granularity: day
        dimension: { type: time }
      - name: order_status
        dimension: { type: categorical }
```

The legacy form declared `entities:`, `dimensions:` and `measures:` as three parallel lists under a `semantic_models:` resource that pointed at a model via `ref()`. The new form has one list — the model's own columns — and hangs the semantic role off each entry.

### The semantic model is now a flag on a dbt model
> "The `semantic_model` key is embedded under `models`."

`enabled: true` is required; `name` is an optional override defaulting to the model's name. The semantic layer stops being a separate resource that *references* the modeling layer and becomes an attribute *of* it.

### Measures are gone
> "Measures are deprecated in the new spec and are replaced with simple metrics."

The deprecation banner on the legacy measures page is explicit about the migration path:

> "Heads up, measures have been deprecated in favor of simple metrics under the `metrics:` key. Migrate by converting each measure to a `type: simple` metric."

The legacy two-step — declare a measure, then declare a metric whose `type_params.measure` points at it — collapses into one declaration:

```yaml
    metrics:
      - name: lifetime_spend_pretax
        type: simple
        agg: sum
        expr: amount_pretax
```

### Metrics live where the data lives, except when they can't
> "Define simple metrics inside the model, and create cross-model metrics under a top-level `metrics` block. Top-level key is required for any metric that depends on metrics or dimensions defined in a different semantic model."

So the top-level `metrics:` block survives, but narrowed to exactly the cross-model case (ratio, derived, conversion). Locality is the default; the global namespace is the exception that composition forces.

### Flattening: `type_params` deprecated
> "The `type_params` key is deprecated."

`expr`, `percentile`, `percentile_type`, `non_additive_dimension`, `join_to_timespine` and `fill_nulls_with` become direct metric keys. Per type: derived's `type_params.metrics` → `input_metrics`; ratio's `numerator`/`denominator` → direct keys; cumulative's `type_params.measure` → `input_metric` "and must reference a metric," with `window`/`grain_to_date`/`period_agg` promoted; conversion's `base_measure`/`conversion_measure` → `base_metric`/`conversion_metric`.

### Time granularity moves to the column
`agg_time_dimension` is "set once at the model level as the default time dimension for all metrics in that semantic model," overridable per metric. `time_granularity` is deprecated in favour of `granularity` declared "on the time dimension column" as its native grain.

### Migration is a command, and one capability regresses
`dbt-autofix deprecations --semantic-layer`, then `dbt parse` and `mf validate-configs`. Package maintainers must re-release; a project cannot migrate ahead of its packages.

> "Cross-project refs unsupported in latest SL YAML spec… In the latest YAML spec, semantic models are defined within model YAML files, and cross-project references are not yet supported."

That is the direct cost of locality: binding semantics to a model file binds them to that model's project.

## Practical Takeaways
- A parallel semantic resource that points at the physical layer drifts from it; making the annotation a property of the column removes the pointer and the drift class with it.
- Deleting an intermediate concept (measure) rather than deprecating its syntax is a real simplification — the two-step measure→metric indirection existed only to name an aggregation twice.
- Locality has a hard edge: the moment a definition must span two projects, the flat global namespace has to come back. Worth expecting in any "define it where it lives" design.
- Shipping a codemod (`dbt-autofix`) with a breaking spec change is what makes the deprecation credible rather than aspirational.

## Related Posts
- [Genie curation best practices (Databricks)](../databricks/260814_genie_curation_best_practices.md)
- [Spotter model optimization (ThoughtSpot)](../thoughtspot/260814_spotter_model_optimization.md)

## Competitive read

Four vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor. The most interesting document in this batch, because dbt is changing the *container* of its semantics, and the direction of the change is the informative part.

(1) **⭐ Semantics attach to columns, 1:1.** "A 1:1 relationship between the physical columns and their semantic definitions," arrived at after years of a separate `semantic_models:` resource pointing at models by `ref()`. The pointer form drifts — a semantic declaration that asserts a column's existence asserts something the semantic layer has no authority over — and the migration removes the pointer. The question this decides: whether a semantic entry *is* a column entry with metadata hanging on it or a separate resource that points at a column, and which axis is canonical for a column's existence. → `docs/spec/semantic_layer.md`.

(2) **The deprecation narrows the split.** Post-migration the vocabulary is entity / dimension / metric — the measure, which was the pure "this column is a number you aggregate" tag, is gone, replaced by a named, reusable aggregate expression with a required `agg`. dbt still requires the *dimension* role and still cannot let one object serve as filter and select target by turns. The question: what forms a named SQL body may take — an aggregate with a required `agg`, or a scalar, a table fragment, a WHERE snippet, a CTE, a window — and whether a dimension role remains required beside it. → `docs/spec/semantic_layer.md`.

(3) **Cross-project refs regressing is the price of locality.** dbt cannot span projects because semantics now live in a model file, and it shipped a *regression* to get locality — a useful external datapoint that trading composition for locality and simplicity is acceptable to serious users. The question: whether a catalog buys locality by giving up composition — bodies that reference other bodies, joins as a resolvable graph — and where that trade sits. → `docs/spec/semantic_layer.md`. _DEFER — the subject is cross-project composition, which no product spec (`docs/spec/`) covers; the precedent is worth citing on both sides whenever composition is weighed._

(4) **Shipping a codemod is the transferable practice.** `dbt-autofix deprecations --semantic-layer` turns a breaking change into a command — a transform from spec vN to vN+1, not a replace. The question: whether a catalog-schema change ships with a "rewrite every body" path, or only a whole-state import that replaces, and whether an existing AST-rewrite cascade could serve as one. Worth noting before the next catalog-schema change. → `docs/spec/semantic_layer.md`.
