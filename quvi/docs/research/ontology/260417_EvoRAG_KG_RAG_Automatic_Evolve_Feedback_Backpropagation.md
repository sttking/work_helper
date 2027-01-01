# EvoRAG: Making Knowledge Graph-based RAG Automatically Evolve through Feedback-driven Backpropagation

**Source** arXiv 2604.15676 · 2026-04-17 · [original](https://arxiv.org/abs/2604.15676) · Zhenbo Fu, Yuanzhe Zhang, Qiange Wang, Hao Yuan, Yuehao Xu, Enze Yi, Yanfeng Zhang, Ge Yu
**Difficulty** L2 · **Verdict** CORE

## Abstract

**As the next step in the enterprise KG-RAG progression of 「HELP (260224)」 → [SHARP (260405)](260405_SHARP_Schema_Aware_Planning_Hybrid_Knowledge_KG_Triple_Verification.md) → [GroundedKG-RAG (260406)](260406_GroundedKG_RAG_Grounded_Knowledge_Graph_Index_Long_Document_QA.md), this paper introduces evolution-based RAG adaptation.**

Knowledge Graph-based RAG (KG-RAG) is a promising paradigm that improves LLM reasoning by retrieving multi-hop paths from the KG. However, existing KG-RAG frameworks suffer degraded performance in real-world scenarios because their pre-captured knowledge dependencies are not aligned with downstream tasks or evolving needs. They lack a mechanism to adapt to task-specific demands or to filter low-contribution knowledge during generation. Feedback on responses is an effective supervision signal for improving KG quality, but the core challenge is connecting response-level feedback to triplet-level contribution and knowledge updates. **EvoRAG** is a self-evolving KG-RAG framework that leverages feedback on generated responses to continuously refine the KG and improve reasoning accuracy; it introduces a **feedback-driven backpropagation** mechanism that attributes feedback to the utility of retrieval paths and propagates it to individual triplets. It improves reasoning accuracy by **+7.34%** over SOTA KG-RAG frameworks. Source: [iDC-NEU/EvoRAG](https://github.com/iDC-NEU/EvoRAG).

## Progression
- **prev** [Schema-Aware Planning and Hybrid Knowledge Toolset for Reliable Knowledge Graph Triple Verification](260405_SHARP_Schema_Aware_Planning_Hybrid_Knowledge_KG_Triple_Verification.md) · 260405
- **prev** [GROUNDEDKG-RAG: Grounded Knowledge Graph Index for Long-document Question Answering](260406_GroundedKG_RAG_Grounded_Knowledge_Graph_Index_Long_Document_QA.md) · 260406
- **next** [CacheRAG: A Semantic Caching System for Retrieval-Augmented Generation in Knowledge Graph Question Answering](260428_CacheRAG_Semantic_Caching_System_RAG_Knowledge_Graph_QA.md) · 260428
- **peer** [AgentKGV: Agentic LLM-RAG Framework with Two-Stage Training for the Fact Verification of Knowledge Graphs](260710_Paper_AgentKGV_Agentic_LLM_RAG_Two_Stage_Training_KG_Fact_Verification.md) · 260710
