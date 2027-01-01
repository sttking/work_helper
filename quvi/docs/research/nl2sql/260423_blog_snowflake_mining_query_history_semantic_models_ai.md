# Mining Query History to Build Better Semantic Models for AI

**Source** Snowflake · 2026-04-23 · [original](https://www.snowflake.com/en/engineering-blog/mining-query-history-to-build-better-semantic-models-for-ai/) · Marek Wydmuch, Valerii Smielov (Snowflake)
**Difficulty** L2 · **Verdict** CORE
⚠️ **One scoping fact reframes the whole pipeline and was missing: Autopilot enriches an *existing* semantic model, it does not bootstrap one.** "To process a query into a suggestion, the query must **exclusively use tables and columns already defined in your semantic model**." Retrieval is filtered twice — first by the table-keyed index, then to queries staying inside the model's tables *and* columns.

## Summary

- Snowflake Semantic View Autopilot builds semantic-model suggestions by mining 90 days of query history — billions of executions — instead of asking anyone to curate the schema by hand.
- A four-stage pipeline carries it: a table-keyed inverted index narrows to thousands of queries, signals become metrics, filters and joins, candidates are ranked, then an LLM names them.
- The accepted artifacts change runtime behaviour rather than sitting as metadata, and every one passes a human reviewer — the system proposes, you curate.

## Progression
This post sits on the nl2sql collection's **semantic-layer construction automation** progression. Where "Why You Need a Semantic Model" (snowflake) advocated for the necessity of a semantic model, this article discloses the concrete operation of a 4-stage pipeline that **leverages query history as the mining data source**. Together with "Wren AI: Semantic Layer Essential" (241210) and Salesforce/Waii-style product articles, it forms a new line: "semantic model automation without manual schema curation."

- **prev** [Are LLM agents good at join order optimization?](../dba_agent/260422_blog_databricks_llm_agents_join_order_optimization.md) · 260422
- **next** [Introducing Cortex Sense: Grounded Context for the Data You Never Modeled](260630_Blog_Introducing_Cortex_Sense_Grounded_Context_Data_You_Never_Modeled.md) · 260630 — Autopilot 4-stage query-history mining that Cortex Sense generalizes into a continuous grounded model
- **next** [How a Semantic View Should Be Built](../ontology/260506_Blog_how_a_semantic_view_should_be_built_snowflake.md) · 260506
- **next** [Snowflake Horizon Context: The Governed Context Layer for AI, BI and Apps](260602_Blog_Snowflake_Horizon_Context_Governed_Context_Layer.md) · 260602 — Semantic View Autopilot mining pipeline reappears in Horizon Context's Enrich stage (NL-AutoContext)
- **next** [Building an Internal Context Layer for AI Agents at Snowflake](../context_memory/260817_Blog_Building_An_Internal_Context_Layer_For_AI_Agents_At_Snowflake.md) · 260817 — same query-log substrate turned validation-side: logs as the eval set refining metric definitions, not as the generation source
- **rival** [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) · 260610 — Optimism about auto-mining query history vs Spotify's 87.5% reject rate (an expert gate is mandatory)
- **rival** [How we built an internal data analytics agent](260619_Blog_How_We_Built_An_Internal_Data_Analytics_Agent.md) · 260619 — auto query-history mining vs human curation
- **rival** [Introducing Genie One, Genie Agents, and Genie Ontology](260616_Blog_Introducing_Genie_One_Genie_Agents_And_Genie_Ontology.md) · 260616 — auto-extracted living graph vs 90-day query-log mining: two substrates for growing the layer from usage
- **peer** [Beyond the Harness: End-to-End Optimization of Context Artifacts for Enterprise Text-to-SQL](260824_Paper_Beyond_The_Harness_End_To_End_Optimization_Of_Context_Artifacts_For_Enterprise_Text_To_SQL.md) · 260824 · [Accelerating Semantic Views with Materializations](../ontology/260812_Blog_Accelerating_Semantic_Views_With_Materializations.md) · 260812
