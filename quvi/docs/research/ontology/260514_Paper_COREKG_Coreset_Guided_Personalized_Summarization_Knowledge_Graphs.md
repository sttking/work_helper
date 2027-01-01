# COREKG: Coreset-Guided Personalized Summarization of Knowledge Graphs

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.14900) · Sohel Aman Khan, Raghava Mutharaju, Supratim Shit
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/SohelKResearch/COREKG

## Abstract

In a large knowledge graph, each user's area of interest differs, but existing summarization handles only general-purpose query logs/coverage and fails to reflect per-user query patterns. This paper proposes a **coreset**-based personalized summarization that selects a triple subset according to user workload via **sensitivity-based importance sampling**. Each triple's sensitivity score quantifies its *relative importance* to the user's queries, and the selected subset approximates the characteristics of the full graph with bounded approximation error. Evaluated on Freebase, WikiData, and DBpedia, it achieves higher query answering accuracy and structural coverage than the state-of-the-art methods — named in the abstract as **GLIMPSE, PPR, iSummary, PEGASUS and APEX²** — while requiring only a tiny fraction of the original graph.

⚠️ *One phrase in the earlier revision's rendering is the paper's own hedge and needs keeping: summaries are built **independently for each user**, and the guarantee is on the **aggregate workload cost**, not per query.*

## Progression
- **prev** [Publication and Maintenance of Relational Data in Enterprise Knowledge Graphs](260304_Publication_Maintenance_Relational_Data_Enterprise_Knowledge_Graphs.md) · 260304
- **prev** [The Semantic Ladder: A Framework for Progressive Formalization of Natural Language Content for Knowledge Graphs and AI Systems](260323_Semantic_Ladder_Framework_Progressive_Formalization_Natural_Language_Knowledge_Graphs.md) · 260323
