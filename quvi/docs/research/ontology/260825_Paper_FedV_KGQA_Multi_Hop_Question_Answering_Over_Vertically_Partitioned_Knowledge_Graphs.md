# FedV-KGQA: Multi-Hop Question Answering over Vertically Partitioned Knowledge Graphs

**Source** ISWC 2026 · 2026-08-25 · [original](https://arxiv.org/abs/2608.24846) · Md Saikat Islam Khan Bappy, Oshani Seneviratne (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The local graph-enrichment procedure, the embedding scheme and what exactly crosses a silo boundary at query time, the topic-entity anchoring mechanism, the three benchmarks and how they were vertically partitioned, and the per-configuration numbers are reconstructed from the abstract and are **unverified**.

## Abstract

Real-world data for knowledge-graph question answering is often distributed across organizations because of **governance and data-sovereignty constraints**. Centralized systems exist but **cannot answer multi-hop questions when the required facts are split across vertically partitioned silos**. **FedV-KGQA** is a framework for multi-hop reasoning over knowledge graphs in which organizations **share entities but own disjoint sets of relations**. The approach combines **local graph enrichment** with **knowledge-graph embeddings** so that raw triples and relation parameters **never leave each silo**, establishing a structural data boundary without requiring centralized graph access. A **topic-entity anchoring** mechanism grounds a question in the correct graph neighbourhood **with no runtime inter-silo communication**. Evaluated over **12 model configurations across three benchmarks**, FedV-KGQA performs strongly, stays **close to centralized performance**, generalizes to **3-hop reasoning**, and is **robust to embedding perturbations**.

## Progression
- **rival** [RSF-GLLM: Bridging the Semantic Gap in Multi-Hop Knowledge Graph QA via Recurrent Soft-Flow and Decoupled LLM Generation](260707_Paper_RSF_GLLM_Bridging_Semantic_Gap_Multi_Hop_KGQA_Recurrent_Soft_Flow.md) · 260707 — improves path scoring over a fully visible graph; this changes the setting rather than the scoring
- **peer** [Demonstrating Online Schema Alignment in Decentralized Knowledge Graphs Querying](260421_Online_Schema_Alignment_Decentralized_Knowledge_Graphs.md) · 260421
