# RAPTOR: Recursive Abstractive Processing for Tree-Organized Retrieval

**Source** arXiv · 2024-01-31 · [original](https://arxiv.org/abs/2401.18059) · Parth Sarthi, Salman Abdullah, Aditi Tuli, Shubh Khanna, Anna Goldie, Christopher D. Manning (Stanford University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

To address a fundamental limitation of traditional RAG — **retrieving only short contiguous chunks and thereby missing a document's overall structure and thematic context** — this paper proposes **RAPTOR (Recursive Abstractive Processing for Tree-Organized Retrieval)**. RAPTOR builds a **tree** by recursively clustering and summarizing a document bottom-up: leaf nodes hold the original text chunks, and higher nodes hold progressively higher-level summaries. At retrieval time information can be drawn from multiple levels at once, capturing detailed facts and the overall theme together. Combined with GPT-4 on the QuALITY benchmark it achieves a **20% absolute accuracy improvement** over the prior state of the art (82.6 vs 62.3), and it is retriever-agnostic — lifting SBERT, BM25 and DPR alike.

## Progression
- **prev** [Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks](../foundations/200522_Retrieval_Augmented_Generation_For_Knowledge_Intensive_NLP_Tasks.md) · 200522
- **next** [TopoChunker: Topology-Aware Agentic Document Chunking Framework](260319_TopoChunker_Topology_Aware_Agentic_Document_Chunking.md) · 260319
- **next** [Adaptive Chunking: Optimizing Chunking-Method Selection for RAG](260326_Adaptive_Chunking_Optimizing_Chunking_Method_Selection_RAG.md) · 260326
- **next** [STAR: Semantic-Tuned and Tail-Adaptive Retriever for Graph-Augmented Generation](260520_Paper_STAR_Semantic_Tuned_Tail_Adaptive_Retriever_Graph_Augmented_Generation.md) · 260520
- **next** [VecTree-RAG: An Agentic Retrieval-Augmented Generation Framework Combining Vector and Tree Retrieval for Efficiency and Accuracy](260725_Paper_VecTree_RAG_Agentic_Vector_And_Tree_Retrieval.md) · 260725 — summary-derived tree as the single mechanism vs source-verified tree for within-document localization only
- **rival** [GraphRAG: From Local to Global with Graph-Based RAG](240424_GraphRAG_From_Local_To_Global.md) · 240424 — two structures for global queries RAG flat retrieval cannot answer: summary tree vs entity-relation graph
