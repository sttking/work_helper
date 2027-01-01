# STAR: Semantic-Tuned and Tail-Adaptive Retriever for Graph-Augmented Generation

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.18765) · Shuai Li, Chen Huang, Duanyu Feng, Wenqiang Lei, See-Kiong Ng (no affiliations are printed on the paper itself)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://anonymous.4open.science/r/STAR-C583 (anonymized review link)

## Abstract
Graph Retrieval Augmented Generation (GraphRAG), the mainstream Large Language Model augmentation approach for multi-hop QA, efficiently extracts information from a Knowledge Graph (KG) using a lightweight retriever. However, existing approaches overlook the intrinsic challenge of sparse semantic information within the graph — this paper's experiments reveal that they produce biased retrieval in the form of Semantic Shortcut Bias and Long-Tail Path Bias, causing inadequate semantic modeling and constraining GraphRAG's effectiveness. As a solution, it proposes STAR (Semantic-Tuned and Tail-Adaptive Retriever) — integrating two core paradigms, token-level interaction learning and path-weighted contrastive learning. The former jointly models query·path via a cross-attention architecture and hard path mining to mitigate Semantic Shortcut Bias, while the latter optimizes the training process with a tailored contrastive learning objective that leverages tail-adaptive path weighting to mitigate Long-Tail Path Bias. In extensive experiments, STAR consistently outperforms baselines across all benchmarks, achieving an average +1.8% retrieval performance·+2.2% LLM QA performance improvement.

## Progression
- **prev** [RAPTOR: Recursive Abstractive Processing for Tree-Organized Retrieval](240131_RAPTOR_Recursive_Abstractive_Processing_Tree_Organized_Retrieval.md) · 240131
- **prev** [TopoChunker: Topology-Aware Agentic Document Chunking Framework](260319_TopoChunker_Topology_Aware_Agentic_Document_Chunking.md) · 260319
- **prev** [Adaptive Chunking: Optimizing Chunking-Method Selection for RAG](260326_Adaptive_Chunking_Optimizing_Chunking_Method_Selection_RAG.md) · 260326
- **prev** [GraphER: An Efficient Graph-Based Enrichment and Reranking Method for RAG](260326_GraphER_Efficient_Graph_Based_Enrichment_Reranking_RAG.md) · 260326
- **prev** [HAGE: Harnessing Agentic Memory via RL-Driven Weighted Graph Evolution](260511_Paper_HAGE_Harnessing_Agentic_Memory_RL_Driven_Weighted_Graph_Evolution.md) · 260511
- **prev** [Why Retrieval-Augmented Generation Fails: A Graph Perspective](260513_Paper_Why_Retrieval_Augmented_Generation_Fails_Graph_Perspective.md) · 260513
- **peer** [ContextRAG: Extraction-Free Hierarchical Graph Construction for Retrieval-Augmented Generation](260520_Paper_ContextRAG_Extraction_Free_Hierarchical_Graph_RAG.md) · 260520
