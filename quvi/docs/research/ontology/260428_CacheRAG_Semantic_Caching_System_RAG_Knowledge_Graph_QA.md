# CacheRAG: A Semantic Caching System for Retrieval-Augmented Generation in Knowledge Graph Question Answering

**Source** arXiv preprint · 2026-04-28 · [original](https://arxiv.org/abs/2604.26176) · Yushi Sun (HKUST, Hong Kong), Lei Chen (HKUST(GZ), Guangzhou & HKUST, Hong Kong)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**As a pair with [「EvoRAG」(260417)](260417_EvoRAG_KG_RAG_Automatic_Evolve_Feedback_Backpropagation.md) that addresses the operational side of enterprise KG-RAG, this paper introduces a RAG cache strategy.**

Combining LLMs with RAG has greatly advanced KGQA, but existing LLM-driven KGQA systems operate like a stateless planner that generates retrieval plans in isolation without exploiting historical query patterns — a fundamental design flaw analogous to a database system that optimizes every query from scratch with no plan cache, causing schema hallucination·limited retrieval coverage. The authors propose **CacheRAG**, a systematic cache-augmented architecture that transforms the stateless planner into a continual learner. Rather than a simple frequency-based cache, it introduces three design principles for LLM context: (1) **Schema-agnostic UI** — two-stage semantic parsing through an Intermediate Semantic Representation (ISR) lets non-experts interact in natural language only, and a Backend Adapter grounds the LLM in local schema context to safely compile to an executable physical query, (2) **Diversity-optimized cache retrieval** — combining a Domain → Aspect two-layer hierarchical index with MMR to maximize the structural diversity of cached examples, mitigating reasoning homogeneity, (3) **Bounded heuristic expansion** — improving retrieval recall via deterministic depth·breadth subgraph operators under a strict complexity guarantee while blocking unbounded API execution risk. On the CRAG dataset it achieves **+13.2% accuracy** and **+17.5% truthfulness** over SOTA.

## Progression
- **prev** [GROUNDEDKG-RAG: Grounded Knowledge Graph Index for Long-document Question Answering](260406_GroundedKG_RAG_Grounded_Knowledge_Graph_Index_Long_Document_QA.md) · 260406
- **prev** [KG-Reasoner: A Reinforced Model for End-to-End Multi-Hop Knowledge Graph Reasoning](260414_KG_Reasoner_Reinforced_End_to_End_Multi_Hop_Knowledge_Graph_Reasoning.md) · 260414
- **prev** [EvoRAG: Making Knowledge Graph-based RAG Automatically Evolve through Feedback-driven Backpropagation](260417_EvoRAG_KG_RAG_Automatic_Evolve_Feedback_Backpropagation.md) · 260417
- **next** [AgentKGV: Agentic LLM-RAG Framework with Two-Stage Training for the Fact Verification of Knowledge Graphs](260710_Paper_AgentKGV_Agentic_LLM_RAG_Two_Stage_Training_KG_Fact_Verification.md) · 260710 — Prior ON(paper)-9 member; both cut retrieval cost at scale — CacheRAG caches, AgentKGV trains the agent not to call.
