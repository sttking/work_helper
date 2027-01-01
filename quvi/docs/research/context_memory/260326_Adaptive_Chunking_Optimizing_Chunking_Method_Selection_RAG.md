# Adaptive Chunking: Optimizing Chunking-Method Selection for RAG

**Source** arXiv · 2026-03-26 · [original](https://arxiv.org/abs/2603.25333) · Paulo Roberto de Moura Junior, Jean Lelong, Annabelle Blangero
**Difficulty** L2 · **Verdict** CORE

## Abstract

The effectiveness of RAG depends heavily on how documents are chunked, yet the conventional "one-size-fits-all" approach fails to capture the diverse structure and meaning of different texts.
**[RAPTOR(240131)](240131_RAPTOR_Recursive_Abstractive_Processing_Tree_Organized_Retrieval.md) applied a single fixed chunking strategy — a recursive clustering + summarization tree — to all documents; this paper breaks through that limitation by automatically selecting the optimal per-document chunking strategy using 5 intrinsic metrics — raising RAG correctness from 62-64% to 72% with no model or prompt changes, and increasing the number of successfully answered questions by 30%+ (49→65).**
With no dedicated evaluation framework for chunking, it has been difficult to compare strategies independently. This paper proposes the **Adaptive Chunking** framework, which selects the most appropriate chunking strategy for each document based on 5 unique intrinsic document-based metrics. It also introduces two new chunkers — an LLM-regex splitter and a split-then-merge recursive splitter — along with post-processing techniques. Across diverse corpora in the legal, technical, and social science domains, it improves RAG correctness from 62-64% to 72% and increases the number of successfully answered questions by more than 30% (49 → 65), all without changing the model or prompt.

## Progression
- **prev** [RAPTOR: Recursive Abstractive Processing for Tree-Organized Retrieval](240131_RAPTOR_Recursive_Abstractive_Processing_Tree_Organized_Retrieval.md) · 240131
- **next** [STAR: Semantic-Tuned and Tail-Adaptive Retriever for Graph-Augmented Generation](260520_Paper_STAR_Semantic_Tuned_Tail_Adaptive_Retriever_Graph_Augmented_Generation.md) · 260520
- **next** [AutoIndex: Learning Representation Programs for Retrieval](260721_Paper_AutoIndex_Learning_Representation_Programs_For_Retrieval.md) · 260721
- **see also** [Noesis: Bidirectional Graph-RAG with Adaptive Parallelism and Cross-Knowledge-Base Semantic Discovery](260816_Paper_Noesis_Bidirectional_Graph_RAG_With_Adaptive_Parallelism_And_Cross_Knowledge_Base_Semantic_Discovery.md) · 260816
