# PAGE-RAG: Evidence-Grounded Adaptive Graph Retrieval for Long-Document Question Answering

**Source** arXiv preprint · 2026-07-21 · [original](https://arxiv.org/abs/2607.19301) · Xingyu Chen, Junxiu An, Jun Guo, Li Wang — **Chengdu University of Information Technology** (Schools of Software Engineering / Statistics / Applied Mathematics; Key Laboratory of Mathematical Meteorology) and **Beihang University** (School of Artificial Intelligence)
**Difficulty** L2 · **Verdict** KEEP
- **Code**: https://github.com/CXY0112/PAGE-RAG

## Abstract
GraphRAG improves long-document QA by adding structure beyond flat retrieval, but PAGE-RAG's premise is that **automatically constructed graphs are inherently incomplete projections of their source documents** — so treating the graph as an *independent knowledge source* produces unreliable retrieval and generation. PAGE-RAG is "projection-aware": it demotes the graph from knowledge store to **semantic skeleton that organizes and navigates document knowledge**, with the original source retained as the thing actually read. On that footing it adds two mechanisms: a **task-adaptive retrieval routing strategy** that selects retrieval behavior per query rather than committing to one traversal mode, and **strict knowledge-boundary control** that keeps generated responses inside available evidence and **abstains** rather than answering beyond the accessible scope. Reported outcomes are competitive answer quality with improved retrieval efficiency and knowledge reliability; code is public.

## Progression
- **prev** [Why Neighborhoods Matter: Traversal Context and Provenance in Agentic GraphRAG](../agent_evaluation/260514_Paper_Why_Neighborhoods_Matter_Traversal_Context_Provenance_Agentic_GraphRAG.md) · 260514
- **prev** [ContextRAG: Extraction-Free Hierarchical Graph Construction for Retrieval-Augmented Generation](260520_Paper_ContextRAG_Extraction_Free_Hierarchical_Graph_RAG.md) · 260520
- **prev** [Query-Aware Flow Diffusion for Graph-Based RAG with Retrieval Guarantees](260520_Paper_Query_Aware_Flow_Diffusion_Graph_RAG_Retrieval_Guarantees.md) · 260520
- **prev** [GROUNDEDKG-RAG: Grounded Knowledge Graph Index for Long-document Question Answering](../ontology/260406_GroundedKG_RAG_Grounded_Knowledge_Graph_Index_Long_Document_QA.md) · 260406
- **next** [Scaling Test-Time Compute in Search Mode](260811_Blog_Scaling_Test_Time_Compute_In_Search_Mode.md) · 260811
