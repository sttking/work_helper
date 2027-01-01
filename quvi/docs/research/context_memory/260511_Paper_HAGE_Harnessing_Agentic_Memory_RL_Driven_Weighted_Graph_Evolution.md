# HAGE: Harnessing Agentic Memory via RL-Driven Weighted Graph Evolution

**Source** arXiv preprint · 2026-05-11 · [original](https://arxiv.org/abs/2605.09942) · Dongming Jiang, Yi Li (UT Dallas), Guanpeng Li (U. Florida), Qiannan Li (UC Davis), Bingzhe Li (UT Dallas, corresponding)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Memory retrieval in agentic LLM systems has been treated as a *static lookup* problem that relies on flat vector search or a fixed binary relational graph. A fixed graph structure, however, cannot express the *strength · confidence · query-dependent relevance* of relations between events. This paper proposes **HAGE** — a *weighted multi-relational memory framework*. Memory is structured as *relation-specific graph views over shared memory nodes*, and each edge carries a trainable relation feature vector. When a query arrives, an LLM-based classifier identifies the relation intent, and a routing network dynamically modulates the dimensions of the corresponding edge embedding. The traversal score is computed as a learned combination of semantic similarity and the query-conditioned edge representation, prioritizing useful relational paths and softly suppressing noisy/weak paths. In addition, the paper proposes an *RL-based training framework* that jointly learns the routing behavior and the edge representations from the downstream task. Empirical results show improved long-horizon reasoning accuracy and a superior accuracy-efficiency Pareto frontier.

## Progression
- **prev** [MemRL: Self-Evolving Agents via Runtime RL on Episodic Memory](260103_MemRL_Self_Evolving_Agents_Via_Runtime_RL.md) · 260103
- **prev** [From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents](260310_blog_microsoft_research_plugmem_rethinking_memory.md) · 260310
- **prev** [Memanto: Typed Semantic Memory with Information-Theoretic Retrieval for Long-Horizon Agents](260423_Memanto_Typed_Semantic_Memory_Information_Theoretic_Retrieval_Long_Horizon_Agents.md) · 260423
- **next** [STAR: Semantic-Tuned and Tail-Adaptive Retriever for Graph-Augmented Generation](260520_Paper_STAR_Semantic_Tuned_Tail_Adaptive_Retriever_Graph_Augmented_Generation.md) · 260520
- **next** [Query-Aware Flow Diffusion for Graph-Based RAG with Retrieval Guarantees](260520_Paper_Query_Aware_Flow_Diffusion_Graph_RAG_Retrieval_Guarantees.md) · 260520
- **next** [Neuro-Symbolic Meta-Policies for Temporal Knowledge-Graph Memory under Partial Observability](260720_Paper_Neuro_Symbolic_Meta_Policies_For_Temporal_Knowledge_Graph_Memory_Under_Partial_Observability.md) · 260720
