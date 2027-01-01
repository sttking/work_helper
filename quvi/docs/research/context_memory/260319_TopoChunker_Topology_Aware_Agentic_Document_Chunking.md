# TopoChunker: Topology-Aware Agentic Document Chunking Framework

**Source** arXiv · 2026-03-19 · [original](https://arxiv.org/abs/2603.18409) · Xiaoyu Liu (Independent Researcher)
**Difficulty** L2 · **Verdict** CORE

## Abstract
Current document-chunking methods for RAG linearize text, removing the intrinsic topological hierarchy and thereby causing 'semantic fragmentation' that degrades downstream retrieval quality.
**Whereas [RAPTOR (240131)](240131_RAPTOR_Recursive_Abstractive_Processing_Tree_Organized_Retrieval.md) builds a hierarchy via a recursive summary tree but presupposes linear chunks for the input text, this paper proposes dual-agent (Inspector·Refiner) chunking that maps the document into a Structured Intermediate Representation to preserve cross-segment topological dependencies themselves — GutenQA·GovReport SOTA, generation accuracy +8.0%p, Recall@3 83.26%, token overhead 23.5%↓.**
TopoChunker is an agentic framework that maps heterogeneous documents into a Structured Intermediate Representation (SIR), explicitly preserving cross-segment dependencies. The Inspector Agent dynamically routes documents through cost-optimized extraction paths, and the Refiner Agent performs capacity auditing and topological context disambiguation. It achieves SOTA on GutenQA and GovReport, showing an 8.0% absolute improvement in generation accuracy over the strongest LLM-based baseline, Recall@3 83.26%, and a 23.5% reduction in token overhead.

## Progression
- **prev** [RAPTOR: Recursive Abstractive Processing for Tree-Organized Retrieval](240131_RAPTOR_Recursive_Abstractive_Processing_Tree_Organized_Retrieval.md) · 240131
- **next** [STAR: Semantic-Tuned and Tail-Adaptive Retriever for Graph-Augmented Generation](260520_Paper_STAR_Semantic_Tuned_Tail_Adaptive_Retriever_Graph_Augmented_Generation.md) · 260520
- **peer** [Noesis: Bidirectional Graph-RAG with Adaptive Parallelism and Cross-Knowledge-Base Semantic Discovery](260816_Paper_Noesis_Bidirectional_Graph_RAG_With_Adaptive_Parallelism_And_Cross_Knowledge_Base_Semantic_Discovery.md) · 260816
