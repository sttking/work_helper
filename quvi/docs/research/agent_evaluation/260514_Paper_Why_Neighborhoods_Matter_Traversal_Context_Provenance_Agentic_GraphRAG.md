# Why Neighborhoods Matter: Traversal Context and Provenance in Agentic GraphRAG

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.15109) · Riccardo Terrenzi, Maximilian von Zastrow, Serkan Ayvaz — all **Centre for Industrial Software, University of Southern Denmark** (Sønderborg)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Retrieval-Augmented Generation can improve factuality by grounding answers in external evidence, but in **Agentic GraphRAG** the very definition of citation faithfulness becomes complicated. In this system the agent traverses a knowledge graph and then produces an answer along with a small number of citations; this paper frames citation faithfulness as a **trajectory-level problem** — the final citation must account not only for supporting the answer but also for the influence of the traversal path, the graph structure, and visited-but-uncited entities. Comparing the effects of isolating/removing/masking cited evidence through controlled ablation, it finds that cited evidence is often necessary (removing it greatly changes the answer and accuracy) but not sufficient — many cases are observed in which uncited traversal context and the surrounding graph structure determine the correct answer. The argument is therefore that citation evaluation for Agentic GraphRAG must extend beyond source support to **provenance over the entire retrieval trajectory**.

## Progression
- **next** [PAGE-RAG: Evidence-Grounded Adaptive Graph Retrieval for Long-Document Question Answering](../context_memory/260721_Paper_PAGE_RAG_Evidence_Grounded_Adaptive_Graph_Retrieval_For_Long_Document_Question_Answering.md) · 260721
- **next** [AgentTrails: Towards Trust and Reuse for Agentic Tasks](260721_Paper_AgentTrails_Towards_Trust_And_Reuse_For_Agentic_Tasks.md) · 260721
- **peer** [Zep: A Temporal Knowledge Graph Architecture for Agent Memory](../context_memory/250120_Paper_Zep_Temporal_Knowledge_Graph_Architecture_Agent_Memory.md) · 250120
