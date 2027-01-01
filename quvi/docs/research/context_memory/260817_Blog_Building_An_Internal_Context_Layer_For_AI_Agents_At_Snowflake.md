# Building an Internal Context Layer for AI Agents at Snowflake

**Source** Snowflake · 2026-08-17 · [original](https://www.snowflake.com/en/blog/snowflake-internal-context-layer-for-ai-agents/) · Aniruth Narayanan, Product Manager (Snowflake)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Snowflake built an internal semantic layer sitting between consumers and raw tables, translating governed business language into physical schemas for both dashboards and agents.
- **Semantic-view materializations** declare which dimension/metric combinations must be fast, letting the backend precompute slices over billion-row event tables.
- Cortex Agents **scan across all semantic views with custom routing instructions** rather than retrieving by embedding top-k; adoption reached 5,600+ employees and 320,000+ queries in one month.

## Progression
This attaches to the semantic-layer-as-LLM-grounding line and the data-agent "context layer" cluster. [Snowflake Horizon Context: A Governed Context Layer](../nl2sql/260602_Blog_Snowflake_Horizon_Context_Governed_Context_Layer.md) and [How a Semantic View Should Be Built](../ontology/260506_Blog_how_a_semantic_view_should_be_built_snowflake.md) are the same organization's product-side statements; [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](../nl2sql/260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) is the exact internal-context-layer-behind-a-data-assistant twin at a different organization.

It also sits as a cross-category member of nl2sql's **NL-AutoContext** authoring-cost line: the line's hand-authored semantic model kept but re-housed as reviewed code, and the query-log substrate that [Mining Query History (260423)](../nl2sql/260423_blog_snowflake_mining_query_history_semantic_models_ai.md) used *generatively* turned validation-side here — the self-correcting eval loop [Cortex Sense (260630)](../nl2sql/260630_Blog_Introducing_Cortex_Sense_Grounded_Context_Data_You_Never_Modeled.md) ships for the auto-built tail, applied instead to the curated head.

The delta is **internal N=1 adoption data plus materialization and dbt-CI mechanics** — an incremental extension rather than a claim-level move. This is roughly the fourth installment of the same Snowflake semantic-layer series, repackaged for the internal-first angle, and neighbour saturation is dense (9–10 inbound on the two nearest nodes), so the same-organization repetition ceiling caps it at KEEP.

- **prev** [Snowflake Horizon Context: The Governed Context Layer for AI, BI and Apps](../nl2sql/260602_Blog_Snowflake_Horizon_Context_Governed_Context_Layer.md) · 260602 — same org's governed context layer, now as an internal deployment with adoption telemetry
- **prev** [How a Semantic View Should Be Built](../ontology/260506_Blog_how_a_semantic_view_should_be_built_snowflake.md) · 260506 — semantic-view authoring guidance instantiated internally with materializations and dbt CI
- **prev** [Mining Query History to Build Better Semantic Models for AI](../nl2sql/260423_blog_snowflake_mining_query_history_semantic_models_ai.md) · 260423 — same query-log substrate turned validation-side: logs as the eval set refining metric definitions, not as the generation source
- **peer** [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](../nl2sql/260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) · 260610 · [From analytics engineer to context engineer](260806_Blog_From_Analytics_Engineer_To_Context_Engineer.md) · 260806 · [Introducing Cortex Sense: Grounded Context for the Data You Never Modeled](../nl2sql/260630_Blog_Introducing_Cortex_Sense_Grounded_Context_Data_You_Never_Modeled.md) · 260630
