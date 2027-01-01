# Beyond the semantic model: composable metrics for AI agents

**Source** Databricks · 2026-12-03 · [original](https://www.databricks.com/blog/beyond-semantic-model-composable-metrics-ai-agents) · Chris Eubank, Justin Talbot, Chen Wang, Michael Zhang, Can Efeoglu
**Difficulty** L2 · **Verdict** KEEP
**Source access** The fetched text omitted the post's SQL and YAML code blocks; claims below rest on the prose and result tables.

## Summary
- Unity Catalog metric views (Beta) can be joined with tables or other metric views in ordinary SQL; `MEASURE()` carries source-row identity, so each row counts once per group and fan/chasm traps are prevented in the engine.
- Relationship constraints declare named, directional links between metric views with cardinality, surfaced in `DESCRIBE TABLE EXTENDED` and `information_schema.table_constraints`, so an agent chooses the joins at query time.
- The pitch is no monolithic or overlapping semantic model per question set; metric governance is separated from analysis scope. No benchmarks or production results are given.

## Progression
Sits on the `NL(blog)-2` semantic-layer line where two earlier entries meet: [「Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents」](251218_blog_dbt_open_source_metricflow_governed_metrics.md) made the governed metric the agent's unit of request, and [「Snowflake Cortex Analyst: Preventing Join Hallucinations and Double Counting」](260201_Cortex_Analyst_Preventing_Join_Hallucinations.md) blocked fan/chasm traps by checking generated SQL against declared relationships. This post moves that check into the engine and drops the single modeled layer, so metrics stay governed while the agent composes them with tables in plain SQL.
- **prev** [Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents](251218_blog_dbt_open_source_metricflow_governed_metrics.md) · 251218 — MetricFlow serves a governed metric by name from one modeled layer; this keeps metrics governed but composes them with tables and other metric views in plain SQL at query time, without one monolithic model
- **prev** [Snowflake Cortex Analyst: Preventing Join Hallucinations and Double Counting](260201_Cortex_Analyst_Preventing_Join_Hallucinations.md) · 260201 — Cortex Analyst blocks fan/chasm traps by validating generated SQL against declared relationships; this moves the guarantee into the engine, where MEASURE() keeps source-row identity whatever SQL the agent writes
- **peer** [Mind the Trap As LLMs Guess the Data Model: Grain-Aware Guards Against Fan-out in Text-to-SQL and Its Benchmarks](261121_Paper_Mind_The_Trap_As_LLMs_Guess_The_Data_Model_Grain_Aware_Guards_Against_Fan_Out_In_Text_To_SQL_And_Its_Benchmarks.md) · 261121
