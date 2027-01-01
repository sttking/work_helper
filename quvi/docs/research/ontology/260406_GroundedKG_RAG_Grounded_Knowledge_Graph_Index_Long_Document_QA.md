# GROUNDEDKG-RAG: Grounded Knowledge Graph Index for Long-document Question Answering

**Source** arXiv preprint · 2026-04-06 · [original](https://arxiv.org/abs/2604.04359) · Tianyi Zhang (getAbstract), Andreas Marfurt (Lucerne University of Applied Sciences and Arts, Switzerland)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**As the next step in the enterprise KG-RAG progression of 「HELP (260224)」 and [SHARP (260405)](260405_SHARP_Schema_Aware_Planning_Hybrid_Knowledge_KG_Triple_Verification.md), this paper addresses hallucination reduction in grounded KG-RAG.**

RAG systems are widely used in modern LLMs to raise generation quality while reducing input context length. This paper addresses a RAG system specialized for long-document QA. Existing approaches rely excessively on LLM-based explanation, incurring high resource consumption and latency, repetitive content generation across layers, and a hallucination problem caused by the absence or limitation of grounding to the source text. To solve this, the paper proposes GroundedKG-RAG, which explicitly extracts and grounds a knowledge graph from the source document. In GroundedKG, nodes are defined as entities and actions, edges as temporal or semantic relations, and each node and edge is grounded to a source-text sentence. The GroundedKG is built via Semantic Role Labeling (SRL) and Abstract Meaning Representation (AMR) parsing, then embedded and used for retrieval. Evaluated on the NarrativeQA dataset, it achieves performance on par with state-of-the-art proprietary long-context models at lower cost, and surpasses competitive baselines.

## Progression
- **prev** [DAGverse: Building Document-Grounded Semantic DAGs from Scientific Papers](260326_DAGverse_Building_Document_Grounded_Semantic_DAGs_Scientific_Papers.md) · 260326
- **prev** [Schema-Aware Planning and Hybrid Knowledge Toolset for Reliable Knowledge Graph Triple Verification](260405_SHARP_Schema_Aware_Planning_Hybrid_Knowledge_KG_Triple_Verification.md) · 260405
- **next** [Knowledge Graph Enhanced Memory-Augmented Retrieval for Long Context Modeling](260612_Paper_Knowledge_Graph_Enhanced_Memory_Augmented_Retrieval_For_Long_Context_Modeling.md) · 260612 — The nearest predecessor — from a static grounded KG index → an inference-time dynamic KG
- **next** [EvoRAG: Making Knowledge Graph-based RAG Automatically Evolve through Feedback-driven Backpropagation](260417_EvoRAG_KG_RAG_Automatic_Evolve_Feedback_Backpropagation.md) · 260417
- **next** [CacheRAG: A Semantic Caching System for Retrieval-Augmented Generation in Knowledge Graph Question Answering](260428_CacheRAG_Semantic_Caching_System_RAG_Knowledge_Graph_QA.md) · 260428
- **next** [AgentKGV: Agentic LLM-RAG Framework with Two-Stage Training for the Fact Verification of Knowledge Graphs](260710_Paper_AgentKGV_Agentic_LLM_RAG_Two_Stage_Training_KG_Fact_Verification.md) · 260710 — ON(paper)-9 enterprise KG-RAG-agent line member that AgentKGV extends with a trained routing/rewriting policy
- **next** [PAGE-RAG: Evidence-Grounded Adaptive Graph Retrieval for Long-Document Question Answering](../context_memory/260721_Paper_PAGE_RAG_Evidence_Grounded_Adaptive_Graph_Retrieval_For_Long_Document_Question_Answering.md) · 260721
- **peer** [KGCaRe: Explainable Complex Conditional Question Answering using Automatic Knowledge Graph Construction and Context Retrieval with LLMs](260810_Paper_KGCaRe_Explainable_Complex_Conditional_Question_Answering_With_Automatic_KG_Construction.md) · 260810
- **see also** [Code-on-Graph: Iterative Programmatic Reasoning via Large Language Models on Knowledge Graphs](260602_Code_on_Graph_Iterative_Programmatic_Reasoning_LLMs_Knowledge_Graphs.md) · 260602
