# Reducing Hallucinations with the Ontology in Palantir AIP

**Source** Palantir · 2025-08-06 · [original](https://blog.palantir.com/reducing-hallucinations-with-the-ontology-in-palantir-aip-288552477383) · Palantir Engineering
**Difficulty** L2 · **Verdict** CORE
- **Full title**: "Reducing Hallucinations with the Ontology in Palantir AIP (Engineering Responsible AI, #1)" — 11 min read

## Summary
- The first post in Palantir's "Engineering Responsible AI" series, giving three ontology-based techniques for reducing LLM hallucination over an enterprise's proprietary data.
- The core is OAG (Ontology-Augmented Generation): inject the structured ontology objects themselves into the LLM context instead of RAG's unstructured text chunks.
- Around it sit two more axes — delegating computation to deterministic logic tools, and holding every AI-generated action for human review — blocking data and computational hallucination.

## Progression
On the foundation where [Ontology — Finding Meaning In Data](230414_Ontology_Finding_Meaning_In_Data.md) established the 3-layer ontology concept, [Building With AIP: Semantic Search](231129_Building_With_AIP_Semantic_Search.md) · 「Process Mining」 · [Data Tools (RAG+OAG)](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) · 「Virtual Tables」 successively expanded data-integration and AI-workflow infrastructure. This post systematically explains the mechanisms by which that ontology structurally blocks LLM hallucination — the OAG pattern, deterministic tool delegation, and the human-review gate.

- **prev** [Building with AIP: Data Tools for RAG/OAG](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) · 240207
- **prev** [Ontology: Finding Meaning in Data](230414_Ontology_Finding_Meaning_In_Data.md) · 230414
- **prev** [Building with AIP: Semantic Search](231129_Building_With_AIP_Semantic_Search.md) · 231129
- **next** [Securing Agents in Production: Agentic Runtime](../agent_engineering/260122_Securing_Agents_In_Production_Agentic_Runtime.md) · 260122
- **next** [From Prototype to Production: Engineering Responsible AI #3](../agent_evaluation/260201_From_Prototype_To_Production_Responsible_AI.md) · 260201
- **next** [Building with AIP: Logic Tools for RAG/OAG](251124_Building_With_AIP_Logic_Tools_RAG_OAG.md) · 251124
- **next** [Connecting AI to Decisions with the Palantir Ontology](251124_Connecting_AI_To_Decisions_With_Ontology.md) · 251124
- **next** [Ontology-Oriented Software Development](251124_Ontology_Oriented_Software_Development.md) · 251124
- **next** [How Palantir AIP Enables UNS for Industry AI](251126_AIP_Enables_UNS_For_Industry_AI.md) · 251126
- **next** [A Better Conversation: Palantir's CSE Pt 1](251126_Customer_Service_Engine_Pt1.md) · 251126
- **next** [Shifting the Enterprise Ontology Paradigm: From the Semantic Web to Palantir](251225_blog_enterprise_ontology_paradigm_semantic_web_to_palantir.md) · 251225
