# Knowledge Graph Enhanced Memory-Augmented Retrieval for Long Context Modeling

**Source** arXiv preprint · 2026-06-12 · [original](https://arxiv.org/abs/2606.14047) · Ghadir Alselwi, Basem Suleiman, Flora D. Salim, Imran Razzak (**UNSW Sydney**), Hao Xue (**HKUST Guangzhou**), Shoaib Jameel (**Southampton**), Hakim Hacid (**Technology Innovation Institute, Abu Dhabi**), Razzak also **MBZUAI**
**Difficulty** L2 · **Verdict** KEEP

## Abstract

**As an extension of the KG-based long-context retrieval / agentic memory cluster running through [「GROUNDEDKG-RAG」(260406)](260406_GroundedKG_RAG_Grounded_Knowledge_Graph_Index_Long_Document_QA.md) and 「Time is Not a Label(260413)」, this paper (KGERMAR) — unlike prior approaches that *attach a fixed KG index to retrieval* — builds a dynamic, context-specific knowledge graph from the input text in real time during inference to track entity state.**

Long-context language modeling is not solved by enlarging the context window alone; it requires maintaining a coherent understanding of entity state and relationships across thousands of tokens — a challenge that semantic similarity alone cannot solve. KGERMAR addresses this by constructing a dynamic, context-specific knowledge graph from the input text during inference, enabling domain-adaptive retrieval that jointly exploits semantic similarity and explicit entity relationships. The framework builds a contextual knowledge graph via real-time entity/relation extraction, then integrates graph-structural embeddings with textual semantics through a multi-component memory architecture. It maintains three memory banks — contextual, semantic, and structural — and fuses the retrieval signals with learned weights to capture both surface-level semantics and deeper relational patterns. Evaluated on SlimPajama (84.7K training examples), WikiText-103 (4,358 examples), PG-19 (100 examples), and Proof-pile (46.3K examples), KGERMAR achieves up to 8.5% lower perplexity and 2–2.5× better memory efficiency than memory-augmented baselines across context lengths of 1K–32K tokens, and shows superior in-context learning performance on five NLU tasks.

## Progression
- **prev** [GROUNDEDKG-RAG: Grounded Knowledge Graph Index for Long-document Question Answering](260406_GroundedKG_RAG_Grounded_Knowledge_Graph_Index_Long_Document_QA.md) · 260406 — The nearest predecessor — from a static grounded KG index → an inference-time dynamic KG
- **prev** [Schema-Aware Planning and Hybrid Knowledge Toolset for Reliable Knowledge Graph Triple Verification](260405_SHARP_Schema_Aware_Planning_Hybrid_Knowledge_KG_Triple_Verification.md) · 260405
- **next** [EvoEmbedding: Evolvable Representations for Long-Context Retrieval and Agentic Memory](../context_memory/260619_Paper_EvoEmbedding_Evolvable_Representations_For_Long_Context_Retrieval_And_Agentic_Memory.md) · 260619
- **peer** [Short-Term-to-Long-Term Memory Transfer for Knowledge Graphs under Partial Observability](260521_Short_Term_To_Long_Term_Memory_Transfer_Knowledge_Graphs_Partial_Observability.md) · 260521
