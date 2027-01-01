# Deliver reliable AI with the dbt Semantic Layer and dbt MCP Server

**Source** dbt Labs · 2026-02-05 · [original](https://www.getdbt.com/blog/dbt-mcp-server-reliable-ai) · Stephen Robb (dbt Labs) — **companion post to an on-demand webinar** of the same name, linked twice in the body ("sign up for our recent webinar and watch the full demo"); the article is promotional content, not a technical write-up
**Difficulty** L2 · **Verdict** CORE

## Summary
- dbt Labs argues the bottleneck for enterprise AI is the context gap — an LLM given only raw data or fragmentary schema cannot know the business logic, so it hallucinates.
- Its answer is dbt as a data control plane: metric definitions, transformations, lineage and tests governed as code in one place, reached by agents through the dbt MCP Server.
- The evidence is thin: M1 Finance is a named customer described with no metrics, and the detailed walkthrough runs on a company dbt admits it invented.

## Progression
In [Ontology: Finding Meaning in Data (230414)](230414_Ontology_Finding_Meaning_In_Data.md), Palantir defined ontology as "a layer that gives meaning to data," and in [Building with AIP: Data Tools for RAG/OAG (240207)](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) it presented a pattern for building RAG/OAG on top of an ontology. This post solves the same problem — for AI to understand business logic, a structured semantic layer is needed — not within the Palantir ecosystem but within the **dbt ecosystem**. What is distinctive is that, through MCP (Model Context Protocol), it provides a standard interface for AI agents to access the semantic layer. It contrasts with Neo4j proposing graph-based context in 「Context Engineering: Connecting the Dots with Graphs」(251124); dbt approaches this with a metric/transformation-centric tabular semantic layer.

- **prev** [Building the Remote dbt MCP Server](../agent_engineering/250826_Blog_Building_The_Remote_Dbt_MCP_Server.md) · 250826 — same dbt MCP line, reliable-AI context via MCP + semantic layer
- **prev** [Ontology: Finding Meaning in Data](230414_Ontology_Finding_Meaning_In_Data.md) · 230414
- **prev** [Building with AIP: Data Tools for RAG/OAG](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) · 240207
- **prev** [Building with AIP: The Ontology SDK](251125_Building_With_AIP_Ontology_SDK.md) · 251125
- **prev** [The Future is a Data Fabric and Mesh, Woven by AI Agents](260109_Blog_future_data_fabric_mesh_woven_ai_agents_wren_ai.md) · 260109
- **prev** [Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents](../nl2sql/251218_blog_dbt_open_source_metricflow_governed_metrics.md) · 251218 — rewired from removed ontology/251014 press release (same MetricFlow Apache-2.0 / OSI open-sourcing thread, deeper source)
- **next** [The Missing Context Layer for AI Agents Over Business Data](../nl2sql/260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md) · 260402
- **peer** [Model for the token, not the table](260817_Blog_Model_For_The_Token_Not_The_Table.md) · 260817
- **theoretical_motivation** [From SQL Generation to Tool Selection: A Domain-Oriented Pattern for MCP Servers](../nl2sql/260822_Paper_From_SQL_Generation_To_Tool_Selection_A_Domain_Oriented_Pattern_For_MCP_Servers.md) · 260822
