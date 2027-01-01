# Snowflake Horizon Context: The Governed Context Layer for AI, BI and Apps

**Source** Snowflake · 2026-06-02 · [original](https://www.snowflake.com/en/blog/horizon-context-governed-context/) · Nick El-Rayess, Danielle Kucera (Snowflake)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Snowflake's answer to metric drift is to put business definitions inside the governance engine, evaluated at query time rather than copied into an external context layer.
- The pipeline is Collect → Enrich → Activate, ending with agents and BI tools discovering governed semantic views over MCP — Claude and Cursor named beside Tableau and Looker.
- Read it as a stated destination rather than a shipped one: the authoring IDE and the estate-wide connectors are private preview, and the post carries no benchmark at all.

## Progression
The semantic-layer line in this collection draws the thesis "governed definitions reduce NL2SQL hallucination" from dbt ([Open Source MetricFlow: Governed Metrics](251218_blog_dbt_open_source_metricflow_governed_metrics.md)) and Wren AI ([The Missing Context Layer for AI Agents Over Business Data](260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md)). Within that stream, Horizon Context differentiates itself along two angles: **(1) integrating governance natively into the query engine rather than as a separate layer ("enforced, not cached"), and (2) exposing semantic views to external agents via MCP**. It takes the same MCP direction as Wren's open-source MDL+MCP context engine, but offers the vendor camp's read of warehouse-native, governance-first.

On the `NL-AutoContext` **authoring-cost** axis it is also a Snowflake-internal successor: [「Mining Query History to Build Better Semantic Models for AI」](260423_blog_snowflake_mining_query_history_semantic_models_ai.md) disclosed the **Semantic View Autopilot** mining pipeline — the very Autopilot that reappears here in the *Enrich* stage, now generalized from query history to auto-converting SQL/Tableau/Power-BI artifacts into semantic views. Horizon Context's own contribution to that axis is **authority as a computed property**: popularity signals mined from access logs pick the authoritative asset among duplicates, a job the predecessors left to the curator.

- **prev** [The Key to Making Text-to-SQL Work](240226_blog_numbers_station_key_making_text_to_sql_work.md) · 240226
- **prev** [Unlocking the Power of Text-to-SQL: How Metadata Makes the Difference](250305_blog_waii_metadata_knowledge_graph_text_to_sql.md) · 250305
- **prev** [Mining Query History to Build Better Semantic Models for AI](260423_blog_snowflake_mining_query_history_semantic_models_ai.md) · 260423 — Semantic View Autopilot mining pipeline reappears in Horizon Context's Enrich stage (NL-AutoContext)
- **next** [Introducing Cortex Sense: Grounded Context for the Data You Never Modeled](260630_Blog_Introducing_Cortex_Sense_Grounded_Context_Data_You_Never_Modeled.md) · 260630 — Horizon Context Activate (auto view discovery + fallback-to-raw) is the substrate Cortex Sense runs on
- **next** [AI on Your Lakehouse: Context Comes in Shapes, Not Queries — Zach Blumenfeld, Neo4j](../ontology/260723_Blog_AI_On_Your_Lakehouse_Context_Comes_In_Shapes_Not_Queries_Zach_Blumenfeld_Neo4j.md) · 260723
- **next** [Building an Internal Context Layer for AI Agents at Snowflake](../context_memory/260817_Blog_Building_An_Internal_Context_Layer_For_AI_Agents_At_Snowflake.md) · 260817 — same org's governed context layer, now as an internal deployment with adoption telemetry
- **rival** [The Missing Context Layer for AI Agents Over Business Data](260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md) · 260402 — warehouse-native governance-first vs open-source MDL+MCP context engine
- **peer** [Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents](251218_blog_dbt_open_source_metricflow_governed_metrics.md) · 251218 · [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) · 260610 · [Beyond RAG: Enterprise Search Meets Analytics Over Unstructured Data](../context_memory/260626_Blog_Beyond_RAG_Enterprise_Search_Meets_Analytics_Over_Unstructured_Data.md) · 260626
- **see also** [How we built an internal data analytics agent](260619_Blog_How_We_Built_An_Internal_Data_Analytics_Agent.md) · 260619
