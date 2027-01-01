# SABET-QA: Temporal Knowledge Graph Question Answering

**Source** arXiv preprint · 2026-08-20 · [original](https://arxiv.org/abs/2608.20083) · Brahim Touayouch (**ENS Paris-Saclay / École Polytechnique**, France) · Mirette Moawad, Dmitry Akulov (**QuickSort Research**, Paris, France). Work conducted at QuickSort Research.
**Difficulty** L2 · **Verdict** KEEP

## Abstract

Question answering over Temporal Knowledge Graphs (TKGQA) requires reasoning over time-sensitive facts represented as quintuples `(s, r, o, [t_s, t_e])`, but existing embedding-based methods process the question in a **single forward pass** and therefore fail on multi-step queries. SABET-QA refines a reasoning state iteratively across `K` hops via a **bidirectional entity–temporal scoring** mechanism and a **slot-aware contextualization** module that aligns question semantics with TKG embeddings; a **differentiable working memory** carries soft intermediate hypotheses across hops, and auxiliary temporal boundaries act as coarse supervision when available. Evaluated on CronQuestions, Complex-CronQuestions, MultiTQ and TimeQuestions, it leads every baseline on all four, with gains concentrated on compositional multi-hop questions and timestamp prediction.

## Progression
- **prev** [RSF-GLLM: Bridging the Semantic Gap in Multi-Hop Knowledge Graph QA via Recurrent Soft-Flow and Decoupled LLM Generation](260707_Paper_RSF_GLLM_Bridging_Semantic_Gap_Multi_Hop_KGQA_Recurrent_Soft_Flow.md) · 260707 — same recurrent soft-state refinement for multi-hop KGQA, on a static KG; this adds the temporal slot
- **prev** [Strikingness-Aware Evaluation for Temporal Knowledge Graph Reasoning](260513_Paper_Strikingness_Aware_Evaluation_Temporal_Knowledge_Graph_Reasoning.md) · 260513
- **peer** [DYNA : Dynamic Episodic Memory Networks for Augmenting Large Language Models with Temporal Knowledge Graphs in Continuous Learning](../context_memory/260614_Paper_DYNA_Dynamic_Episodic_Memory_Networks_Temporal_Knowledge_Graphs_Continuous_Learning.md) · 260614
