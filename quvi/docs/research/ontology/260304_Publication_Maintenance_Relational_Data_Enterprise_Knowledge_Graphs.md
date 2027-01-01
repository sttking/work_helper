# Publication and Maintenance of Relational Data in Enterprise Knowledge Graphs

**Source** arXiv preprint · 2026-03-04 · [original](https://arxiv.org/abs/2603.04184) · Vânia Maria Ponte Vidal, Narciso Arruda, Carlos Brito (**Depto. de Computação, UFC**, Fortaleza, Brazil) · Valéria Magalhães Pequeno (**TechLab, Univ. Autónoma de Lisboa**, Portugal) · Marco Antonio Casanova (**Depto. de Informática, PUC-Rio**, Brazil). Funded by FAPERJ E-26/204.322/2024 and CNPq 305587/2021-8
**Difficulty** L2 · **Verdict** CORE

## Abstract

Enterprise knowledge graphs (EKGs) are framed as "a novel paradigm for consolidating and semantically integrating large numbers of heterogeneous data sources into a comprehensive dataspace," whose goal is "to provide a **data layer that is semantically connected to enterprise data, so that applications can have integrated access to enterprise data sources through that semantic layer**." To make legacy relational sources reachable through that graph, an **RDF view of the relational data (RDB2RDF view)** is required; materializing it improves query performance and data availability but demands continuous maintenance against updates. The paper proposes a **formal framework** for constructing the materialized data graph of an RDB2RDF view and for **incrementally maintaining** it, plus "an architecture and algorithms for implementing the proposed framework."

⚠️ *This is a purely formal/architectural contribution — the paper contains **no experimental evaluation, no benchmarks, and no complexity analysis**. Its stated central result is a **correctness** theorem: "changesets computed according to the formal framework correctly maintain the RDB2RDF views."*

## Progression
- **next** [Demand-Driven Context: A Methodology for Coherent Knowledge Bases Through Agent Failure](../context_memory/260505_Blog_Demand_Driven_Context_Coherent_Knowledge_Bases_Through_Agent_Failure.md) · 260505
- **next** [COREKG: Coreset-Guided Personalized Summarization of Knowledge Graphs](260514_Paper_COREKG_Coreset_Guided_Personalized_Summarization_Knowledge_Graphs.md) · 260514
- **next** [SemRepo: A Knowledge Graph for Research Software and Its Scholarly Ecosystem](260513_Paper_SemRepo_Knowledge_Graph_Research_Software_Scholarly_Ecosystem.md) · 260513
- **next** [Accelerating Semantic Views with Materializations](260812_Blog_Accelerating_Semantic_Views_With_Materializations.md) · 260812
- **next** [IncrConsist: Efficient Incremental Consistency Maintenance for LLM-Maintained Knowledge Bases](../context_memory/260915_Paper_IncrConsist_Efficient_Incremental_Consistency_Maintenance_For_LLM_Maintained_Knowledge_Bases.md) · 260915 — incremental maintenance of materialized RDB2RDF views propagates only the delta; IncrConsist carries the affected-set principle over to natural-language assertions, where provenance edges have unequal strength
- **see also** [Knowledge Graphs as the Missing Data Layer for LLM-Based Industrial Asset Operations](260526_Knowledge_Graphs_As_The_Missing_Data_Layer_For_LLM_Industrial_Asset_Operations.md) · 260526
