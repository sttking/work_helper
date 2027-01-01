# DOTRAG: Retrieval-Time Reasoning Along Paths

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.18760) · Larnell Moore, Naihao Deng, Rada Mihalcea, Farnaz Jahanbakhsh (affiliations not specified on arXiv page)
**Difficulty** L2 · **Verdict** CORE

## Abstract
Graph Retrieval-Augmented Generation (GraphRAG) is dominated by the retrieve-then-reason paradigm, which heuristically retrieves context and then reasons. This approach fails to adapt to the query-specific logic needed for complex multi-hop tasks, so it accumulates irrelevant context or misses the correct relational path. This paper proposes DotRAG — a training-free GraphRAG framework that reformulates retrieval as a reasoning process along paths. It generates query-conditioned constraints to guide graph exploration, prunes irrelevant regions, and iteratively discovers relational paths without an explicit step-by-step reasoning chain. It introduces Division of Thought (DOT), an abstraction that decomposes retrieval into localized search spaces and adapts the search strategy per query. On MetaQA and UltraDomain, DotRAG achieves SOTA performance, demonstrating the effectiveness of reasoning-guided retrieval with consistent improvements on multi-hop tasks.

## Progression
- **prev** [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529
- **prev** [GraphER: An Efficient Graph-Based Enrichment and Reranking Method for RAG](260326_GraphER_Efficient_Graph_Based_Enrichment_Reranking_RAG.md) · 260326
- **prev** [Doctor-RAG: Failure-Aware Repair for Agentic Retrieval-Augmented Generation](260401_Doctor_RAG_Failure_Aware_Repair_Agentic_RAG.md) · 260401
- **prev** [Scaling Retrieval-Augmented Reasoning with Parallel Search and Explicit Merging](260513_Paper_Scaling_Retrieval_Augmented_Reasoning_Parallel_Search_Explicit_Merging.md) · 260513
- **peer** [Dissecting Agentic RAG: A Component Ablation for Multi-Hop QA with a Local 7B Model](260619_Paper_Dissecting_Agentic_RAG_A_Component_Ablation_For_Multi_Hop_QA_With_A_Local_7B_Model.md) · 260619 · [Query-Aware Flow Diffusion for Graph-Based RAG with Retrieval Guarantees](260520_Paper_Query_Aware_Flow_Diffusion_Graph_RAG_Retrieval_Guarantees.md) · 260520 · [VecTree-RAG: An Agentic Retrieval-Augmented Generation Framework Combining Vector and Tree Retrieval for Efficiency and Accuracy](260725_Paper_VecTree_RAG_Agentic_Vector_And_Tree_Retrieval.md) · 260725
