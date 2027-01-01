# ContextRAG: Extraction-Free Hierarchical Graph Construction for Retrieval-Augmented Generation

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.19735) · Roman Prosvirnin, Sergei Kuznetsov, Seungmin Jin (all HSE University; Seungmin Jin corresponding)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Graph-based RAG typically performs LLM-based entity/relation extraction in the indexing stage, incurring large token cost. ContextRAG proposes a way to build graph topology without LLM extraction. The core is constructing a hierarchical concept lattice via Formal Concept Analysis (FCA) using residual-quantization k-means and Lukasiewicz residuated logic. For the index build on a 130-task dataset, it uses only 30 LLM calls / 22,073 tokens, reporting roughly 1,000× cost savings over a comparison graph RAG that requires about 23M tokens. It achieves an overall F1 of 33.6% and 36.8% F1 on multi-hop tasks, and queries that retrieve lattice-derived nodes show a +3.9pp F1 improvement (the authors interpret this as a diagnostic correlation and withhold any causal claim).

## Progression
- **next** [AutoIndex: Learning Representation Programs for Retrieval](260721_Paper_AutoIndex_Learning_Representation_Programs_For_Retrieval.md) · 260721
- **next** [PAGE-RAG: Evidence-Grounded Adaptive Graph Retrieval for Long-Document Question Answering](260721_Paper_PAGE_RAG_Evidence_Grounded_Adaptive_Graph_Retrieval_For_Long_Document_Question_Answering.md) · 260721
- **peer** [SAG: SQL-Retrieval Augmented Generation with Query-Time Dynamic Hyperedges](260614_Paper_SAG_SQL_Retrieval_Augmented_Generation_With_Query_Time_Dynamic_Hyperedges.md) · 260614 · [STAR: Semantic-Tuned and Tail-Adaptive Retriever for Graph-Augmented Generation](260520_Paper_STAR_Semantic_Tuned_Tail_Adaptive_Retriever_Graph_Augmented_Generation.md) · 260520 · [Query-Aware Flow Diffusion for Graph-Based RAG with Retrieval Guarantees](260520_Paper_Query_Aware_Flow_Diffusion_Graph_RAG_Retrieval_Guarantees.md) · 260520
