# Inside OpenAI's In-House Data Agent

**Source** OpenAI · 2025-10-01 · [original](https://openai.com/index/inside-our-in-house-data-agent/) · 🔴 **Bonnie Xu, Aravind Suresh, Emma Tang** (OpenAI, Engineering) _(returns 403 to both curl and WebFetch; verified via the Wayback capture `20260129232402`)_
**Difficulty** L3 · **Verdict** CORE

## Summary
- OpenAI's internal-only data agent serves 3.5k employees over 70k datasets and 600+ petabytes, carrying them from question to insight in minutes rather than days.
- Its whole design principle is grounding in six layers of context, and the layer no other in-house case study carries is Codex enrichment — meaning read out of the code that produces a table.
- The agent is unnamed here: the "Kepler" attribution this archive carries came from somewhere else and needs a source check.

## Progression
As the next step in the progression where [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) introduced automatic table recommendation (table selection) via an OpenSearch vector DB, and the Snowflake vendor line advanced the explicit articulation of business context with a YAML semantic model + Verified Query Repository, this article unifies metadata RAG and institutional-knowledge (Slack/Docs/Notion) integration into a single grounding layer via OpenAI Kepler's 6-layer context architecture. It is an evolution from explicit semantic-model definition to the automatic collection and integration of an organization's tacit knowledge (metric definitions, codenames, calculation logic), and self-learning memory automates accuracy improvement over time.

- **prev** [Building Effective Agents](../agent_engineering/241219_Building_Effective_Agents.md) · 241219
- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **prev** [Harness Engineering](../agent_engineering/250801_Harness_Engineering.md) · 250801
- **prev** [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) · 240402
- **prev** [Build Your Own AI Data Analyst](250828_Blog_Build_Your_Own_AI_Data_Analyst.md) · 250828 — Chronologically earliest member of the in-house-data-agent lineage; Kepler reaches the same stance a month later
- **next** [Building DataBot: Always-On Data Assistant](260206_Building_DataBot_Always_On_Data_Assistant.md) · 260206
- **next** [The Missing Context Layer for AI Agents Over Business Data](260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md) · 260402
- **next** [How a Semantic View Should Be Built](../ontology/260506_Blog_how_a_semantic_view_should_be_built_snowflake.md) · 260506
- **next** [Building Reliable Data Analytics Agents: Lessons from the KDD Cup](261008_Blog_Building_Reliable_Data_Analytics_Agents_Lessons_From_The_KDD_Cup.md) · 261008 — OpenAI grounds its data agent in six layers of curated context; the KDD Cup harness, with no curated layer and a fixed 35B model, computes a scouting brief of joins, units, nulls and row grain at run time instead
- **rival** [From SQL Generation to Tool Selection: A Domain-Oriented Pattern for MCP Servers](260822_Paper_From_SQL_Generation_To_Tool_Selection_A_Domain_Oriented_Pattern_For_MCP_Servers.md) · 260822 — opposite pole: raw SQL on rich metadata vs. verticalized tool selection
- **see also** [Beyond the Harness: End-to-End Optimization of Context Artifacts for Enterprise Text-to-SQL](260824_Paper_Beyond_The_Harness_End_To_End_Optimization_Of_Context_Artifacts_For_Enterprise_Text_To_SQL.md) · 260824
