# The Missing Context Layer for AI Agents Over Business Data

**Source** Wren AI · 2026-04-02 · [original](https://www.getwren.ai/post/the-missing-context-layer-for-ai-agents-over-business-data) · Howard Chi / Wren AI (Canner)
**Difficulty** L3 · **Verdict** CORE
- **Subtitle**: *"Why we rebuilt Wren Engine from a context layer into an open context engine, and what we learned along the way"*

## Summary
- Wren re-labels its core from "semantic layer" to "open context engine for AI agents": context can no longer be descriptive documentation, it has to be operational.
- The consumer moves from BI dashboards to multi-surface — MCP clients, agent frameworks, embedded copilots — so MCP-native becomes the first-class deployment surface.
- Read against us the primitives do not move: MDL's Model, relationships and calculated fields stay put, and what changes is the surface and the Rust/DataFusion runtime.

> 📌 **Execution confirmed and dated (2026-08-20, from a local clone at `~/src/ref/WrenAI`).** This post declares the rebuild; the repo shows it landing **one month later**. On **2026-05-04** commit `4efc3245` removed `wren-ai-service/` and `wren-ui/` from `main` (810 files, −161,579 lines) and folded the separate `Canner/wren-engine` repo in under `core/`; the announcement is dated **2026-05-07**. The BI application this post moves away from is preserved on branch `legacy/v1` as **"Wren GenBI Classic."** So the "departure from its own position" read above is not positioning — the old product was branched off and the new one ships as `core/wren` (Python CLI) over `core/wren-core*` (Rust). Full account: [Architecture §Repo context](../competitors/wrenai/260814_architecture.md).

## Progression
If Wren's 2024-12 1.0 post proposed an *"open-source semantic layer for text-to-SQL,"* this article is a declaration that consciously departs from that position just 16 months later. Looking at the broader movement in the same camp — [dbt open-sourcing MetricFlow (251218)](251218_blog_dbt_open_source_metricflow_governed_metrics.md), [launching the dbt MCP Server (260205)](../ontology/260205_blog_dbt_semantic_layer_mcp_server_reliable_ai.md), [AtScale's "Autonomous AI Without Semantic Layer Is Just Expensive Guessing" (260305)](../ontology/260305_blog_autonomous_ai_without_semantic_layer_expensive_guessing.md) proposing governed semantic exposure through MCP, and [Snowflake Semantic View Autopilot (260506)](../ontology/260506_Blog_how_a_semantic_view_should_be_built_snowflake.md) replacing manual authoring with evidence-synthesis — all of these signal a convergence from "**the era when people hand-wrote semantic layers for BI**" to "**the era when agents plug into MCP-native context engines**," and Wren AI is a case that directly declares that transition as a change to its own product identity. It also contrasts with the trend of [OpenAI Kepler 251001](251001_Inside_Our_In_House_Data_Agent.md) proposing a *"raw SQL agent on description-rich metadata"* direction and 「Databricks Genie next-gen」 (260426, since removed from the collection) adopting *"semantic asset reuse"* — Wren makes the opposite design decision, retaining and strengthening typed primitives (Metric evolved into Cube, Relationship, Model) while delegating the agent to the outside.

- **prev** [Inside Our In-House Data Agent](251001_Inside_Our_In_House_Data_Agent.md) · 251001
- **prev** [Deliver reliable AI with the dbt Semantic Layer and dbt MCP Server](../ontology/260205_blog_dbt_semantic_layer_mcp_server_reliable_ai.md) · 260205
- **prev** [Autonomous AI Without a Semantic Layer Is Just Expensive Guessing](../ontology/260305_blog_autonomous_ai_without_semantic_layer_expensive_guessing.md) · 260305
- **prev** [The Future is a Data Fabric and Mesh, Woven by AI Agents](../ontology/260109_Blog_future_data_fabric_mesh_woven_ai_agents_wren_ai.md) · 260109
- **prev** [Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents](251218_blog_dbt_open_source_metricflow_governed_metrics.md) · 251218 — rewired from removed ontology/251014 press release (same MetricFlow Apache-2.0 / OSI open-sourcing thread, deeper source)
- **next** [How we built an internal data analytics agent](260619_Blog_How_We_Built_An_Internal_Data_Analytics_Agent.md) · 260619 — vendor missing-context-layer thesis to in-house validation
- **next** [How a Semantic View Should Be Built](../ontology/260506_Blog_how_a_semantic_view_should_be_built_snowflake.md) · 260506
- **next** [AI on Your Lakehouse: Context Comes in Shapes, Not Queries — Zach Blumenfeld, Neo4j](../ontology/260723_Blog_AI_On_Your_Lakehouse_Context_Comes_In_Shapes_Not_Queries_Zach_Blumenfeld_Neo4j.md) · 260723
- **rival** [Snowflake Horizon Context: The Governed Context Layer for AI, BI and Apps](260602_Blog_Snowflake_Horizon_Context_Governed_Context_Layer.md) · 260602 — warehouse-native governance-first vs open-source MDL+MCP context engine
- **peer** [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) · 260610
