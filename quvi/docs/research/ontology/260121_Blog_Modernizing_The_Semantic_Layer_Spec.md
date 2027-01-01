# Modernizing the Semantic Layer Spec

**Source** dbt Labs · 2026-01-21 · [original](https://docs.getdbt.com/blog/modernizing-the-semantic-layer-spec) · **Dave Connors, Product Manager at dbt Labs** — dbt Developer Blog, **5-min read**
**Difficulty** L2 · **Verdict** CORE

## Summary
- dbt Labs redesigns the Semantic Layer spec because "defining metrics was just plain hard," shipping with the Fusion engine as part of a wider authoring-layer overhaul.
- Three changes: the measure concept is removed so a metric declares its own aggregation; deep nesting is flattened; semantic annotations move into the model's own YAML entry.
- `dbt-autofix deprecations --semantic-layer` migrates legacy code automatically, and the spec is not OSI itself — alignment with Snowflake and Tableau is only being explored.

## Progression
In [Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents (251218)](../nl2sql/251218_blog_dbt_open_source_metricflow_governed_metrics.md), dbt open-sourced MetricFlow under Apache 2.0 and declared alignment with the OSI standard — if that article was a governance move to *release* the semantic compilation engine, this post **redesigns the authoring spec itself** that the engine consumes, simplifying the authoring experience via measure→metric flattening, nesting reduction, and model YAML integration. The OSI alignment promised in the MetricFlow article is made concrete here as "this spec is not OSI itself, and future alignment is being explored" — that is, dbt's own spec modernization comes before joining OSI.

- **prev** [Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents](../nl2sql/251218_blog_dbt_open_source_metricflow_governed_metrics.md) · 251218 — rewired from removed ontology/251014 press release (same MetricFlow Apache-2.0 / OSI open-sourcing thread, deeper source)
- **next** [Autonomous AI Without a Semantic Layer Is Just Expensive Guessing](260305_blog_autonomous_ai_without_semantic_layer_expensive_guessing.md) · 260305
- **next** [Knowledge-Centric Information Systems](260701_Paper_Knowledge_Centric_Information_Systems.md) · 260701
- **peer** [Abstractions of Queries in Ontology-Based Data Access](260623_Paper_Abstractions_Of_Queries_In_Ontology_Based_Data_Access.md) · 260623
