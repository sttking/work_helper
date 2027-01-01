# Autonomous AI Without a Semantic Layer Is Just Expensive Guessing

**Source** AtScale · 2026-03-05 · [original](https://www.atscale.com/blog/autonomous-ai-semantic-layer-governance/) · Dave Mariani (AtScale) — **the post states no job title**; co-presenter of the underlying webinar was **Denny Lee (Databricks)**
**Difficulty** L2 · **Verdict** CORE

## Summary
- A recap of AtScale and Databricks' joint webinar: a governed semantic layer is the precondition for agentic AI, because LLMs are probabilistic and enterprise metrics cannot be.
- Over MCP the agent discovers metric, dimension and hierarchy metadata and issues simple logical queries with "no joins required", so the numbers hold however the question is phrased.
- The stake is prescriptive: once an agent acts headlessly on a threshold, "incorrect metrics translate directly into incorrect actions" at unprecedented scale.

## Progression
Whereas [Ontology: Finding Meaning in Data (230414)](230414_Ontology_Finding_Meaning_In_Data.md) and [Connecting AI to Decisions with the Palantir Ontology (251124)](251124_Connecting_AI_To_Decisions_With_Ontology.md) presented Palantir's pattern of building AI decision-making on top of an ontology, this post implements the same principle — a governed semantic model as a precondition for AI action — in the **AtScale + Databricks** ecosystem. Just as [Building with AIP: Data Tools for RAG/OAG (240207)](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) showed the pattern of RAG/OAG accessing data through the ontology, here MCP serves as the interface between the agent and the semantic layer. There is an approach difference in that Palantir's ontology is object-centric while AtScale's semantic layer is metric-centric (dimension, measure, hierarchy), and both arrive at the same conclusion: "AI must not explore the raw schema directly."

- **prev** [Ontology: Finding Meaning in Data](230414_Ontology_Finding_Meaning_In_Data.md) · 230414
- **prev** [Building with AIP: Data Tools for RAG/OAG](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) · 240207
- **prev** [Connecting AI to Decisions with the Palantir Ontology](251124_Connecting_AI_To_Decisions_With_Ontology.md) · 251124
- **prev** [Building with AIP: The Ontology SDK](251125_Building_With_AIP_Ontology_SDK.md) · 251125
- **prev** [The Future is a Data Fabric and Mesh, Woven by AI Agents](260109_Blog_future_data_fabric_mesh_woven_ai_agents_wren_ai.md) · 260109
- **prev** [Modernizing the Semantic Layer Spec](260121_Blog_Modernizing_The_Semantic_Layer_Spec.md) · 260121
- **next** [Ontology-Grounded Reasoning with Cortex Agents](260525_blog_snowflake_ontology_grounded_cortex_agents.md) · 260525 — Without a semantic layer it's expensive guesswork
- **next** [The Missing Context Layer for AI Agents Over Business Data](../nl2sql/260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md) · 260402
- **next** [Introducing Genie One, Genie Agents, and Genie Ontology](../nl2sql/260616_Blog_Introducing_Genie_One_Genie_Agents_And_Genie_Ontology.md) · 260616
- **next** [AI Can't Run on Untrusted Data: Why Agentic Analytics Requires Live Semantic Connectivity](260311_blog_agentic_analytics_requires_live_semantic_connectivity.md) · 260311
