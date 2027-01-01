# Noesis: Bidirectional Graph-RAG with Adaptive Parallelism and Cross-Knowledge-Base Semantic Discovery

**Source** arXiv preprint · 2026-08-16 · [original](https://arxiv.org/abs/2608.15919) · Nicola Cogotti (affiliation not listed on the arXiv abstract page; single author)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The bidirectional traversal algorithm, the AIMD controller's parameters, the domain-aware quantization scheme, the routing criterion, and the HotpotQA evaluation conditions are reconstructed from the abstract and are **unverified**.

## Abstract

**Noesis** is a decoupled Graph-RAG architecture built from four algorithms. **Bidirectional graph traversal with context resolution** mimics human reading — following references forward and backward rather than expanding in one direction. An **AIMD concurrency controller** (additive-increase/multiplicative-decrease, the TCP congestion-control discipline) yields a reported **23× speedup** on ingestion. **Domain-aware quantization for MoE models** gives **6.3× speedup on consumer GPUs**. **Cross-knowledge-base semantic routing** enables multi-domain reasoning by selecting among knowledge bases rather than querying one merged index. On **HotpotQA** it reports **59.5 EM / 74.7 F1**, described as surpassing GraphRAG by **+27.8 EM** while using a **35B on-premises model rather than GPT-4o**. On long documents it reports **90% precision on long-range causal edges inaccessible to chunk-independent extraction**.

## Progression
- **peer** [ACE-GraphRAG: Agentic Context Engineering for Hierarchical GraphRAG](260802_Paper_ACE_GraphRAG_Agentic_Context_Engineering_For_Hierarchical_GraphRAG.md) · 260802 · [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529 · [TopoChunker: Topology-Aware Agentic Document Chunking Framework](260319_TopoChunker_Topology_Aware_Agentic_Document_Chunking.md) · 260319
- **see also** [Adaptive Chunking: Optimizing Chunking-Method Selection for RAG](260326_Adaptive_Chunking_Optimizing_Chunking_Method_Selection_RAG.md) · 260326
