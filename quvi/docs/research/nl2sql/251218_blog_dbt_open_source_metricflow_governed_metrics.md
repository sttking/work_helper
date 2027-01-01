# Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents

**Source** dbt Labs · 2025-12-18 · [original](https://www.getdbt.com/blog/open-source-metricflow-governed-metrics) · **Ryan Segar** (dbt Labs) — announced at **Coalesce 2025**
**Difficulty** L2 · **Verdict** CORE

## Summary

- dbt open-sources MetricFlow under Apache 2.0 so the governed-metric engine becomes shared infrastructure rather than one vendor's differentiator, co-governed with Snowflake and Salesforce via OSI.
- The pitch to agents: ask for a metric by name and get proven SQL back, because definitions are authored, versioned and access-governed once so every tool returns the same answer everywhere.
- Relative to QUVI it is the opposite execution of a shared goal: MetricFlow compiles SQL from a pre-classified IR, SQL_AGENT writes raw SQL over a curated catalog with roles decided at query time.

## Progression
**Sits on the semantic-layer strategy line of NL2SQL product vendors.** Whereas [Looker Conversational Analytics API (250825)](250825_Looker_Conversational_Analytics_API.md) built its LookML semantic layer inside its own platform, dbt Labs differentiates itself by open-sourcing MetricFlow under Apache 2.0 to provide a platform-agnostic governed-metric engine. In particular, standardizing cross-vendor semantic interchange through the OSI initiative moves away from single-vendor lock-in, and like ThoughtSpot Spotter's (241113) search-token-based deterministic SQL generation, it shares the approach of routing the LLM through a governed abstraction layer rather than having it directly generate raw SQL. There is a structural correspondence directly comparable to QUVI's semantic layer.

- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **prev** [Introducing Spotter: Your AI Analyst](241113_blog_thoughtspot_spotter_ai_analyst.md) · 241113
- **prev** [Understanding Looker's Conversational Analytics API](250825_Looker_Conversational_Analytics_API.md) · 250825
- **next** [Modernizing the Semantic Layer Spec](../ontology/260121_Blog_Modernizing_The_Semantic_Layer_Spec.md) · 260121 — rewired from removed ontology/251014 press release (same MetricFlow Apache-2.0 / OSI open-sourcing thread, deeper source)
- **next** [Deliver reliable AI with the dbt Semantic Layer and dbt MCP Server](../ontology/260205_blog_dbt_semantic_layer_mcp_server_reliable_ai.md) · 260205 — rewired from removed ontology/251014 press release (same MetricFlow Apache-2.0 / OSI open-sourcing thread, deeper source)
- **next** [The Missing Context Layer for AI Agents Over Business Data](260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md) · 260402 — rewired from removed ontology/251014 press release (same MetricFlow Apache-2.0 / OSI open-sourcing thread, deeper source)
- **next** [Beyond the semantic model: composable metrics for AI agents](261203_Blog_Beyond_The_Semantic_Model_Composable_Metrics_For_AI_Agents.md) · 261203 — MetricFlow serves a governed metric by name from one modeled layer; this keeps metrics governed but composes them with tables and other metric views in plain SQL at query time, without one monolithic model
- **peer** [Snowflake Horizon Context: The Governed Context Layer for AI, BI and Apps](260602_Blog_Snowflake_Horizon_Context_Governed_Context_Layer.md) · 260602
