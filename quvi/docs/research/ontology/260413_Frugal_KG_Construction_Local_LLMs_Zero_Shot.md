# Frugal Knowledge Graph Construction with Local LLMs: A Zero-Shot Pipeline, Self-Consistency and Wisdom of Artificial Crowds

**Source** arXiv preprint · 2026-04-13 · [original](https://arxiv.org/abs/2604.11104) · Pierre Jourlin (Avignon Université, Laboratoire d'Informatique d'Avignon — LIA)
**Difficulty** L2 · **Verdict** CORE
- **System name**: **SYNSYNTH** — code at github.com/jourlin/synsynth (Hypocratic license)

## Abstract

**As the next step in the ontology-guided KG construction progression of [«OntoKG» (260403)](260403_OntoKG_Ontology_Oriented_KG_Construction_Intrinsic_Relational_Routing.md)·[«DIAL-KG» (260320)](260320_DIAL_KG_Schema_Free_Incremental_Knowledge_Graph_Construction.md), this paper addresses cost-efficient KG construction.**

This is an empirical study of a multi-model zero-shot knowledge graph construction framework (SYNSYNTH) that leverages local quantized LLMs on consumer-grade hardware. It proposes an automated evaluation methodology combining two established benchmarks (Re-DocRED, HotpotQA), WebQuestionsSP-style synthetic test data, and the RAGAS evaluation system. On 500 document-level relations, it achieved F1 0.70 +/- 0.041 without training (the supervised DREEAM baseline is 80.2, ATLOP 77.8; published zero-shot GPT-3 ~30 and ChatGPT ~25), and text-to-query conversion recorded 0.80 +/- 0.06 accuracy on 200 samples. Multi-hop reasoning achieved Exact Match 0.46 +/- 0.04 on 500 HotpotQA questions and RAGAS faithfulness 0.96 +/- 0.04 on 50 samples.

On **181 questions unsolvable at T≈0**, self-consistency (k=5, T=0.7) recovers up to **23% EM** with a single MoE model, while the cross-model oracle (3 architectures × 5 samples) reaches **46.4%**. The study reports an **agreement paradox**: strong consensus among samples signals *collective hallucination* rather than a reliable answer. Extending to the full 500-question pipeline, self-consistency (k=3) raises EM 0.46 → 0.48; a **confidence-routing cascade** (Phi-4 → GPT-OSS, k=5) reaches **EM 0.55**, the paper's best result, with 45.4% of questions rerouted. Finally, V3 prompt engineering applied to other models does **not** reproduce the gains seen with Gemma-4, confirming a specific prompt/model interaction. The entire system runs in ~5 h on a single **RTX 3090** (8 h with cascade), without any training, for an estimated **0.09 kg CO₂eq**. All CIs are 95% bootstrap (1,000 iterations).

## Progression
- **prev** [DIAL-KG: Schema-Free Incremental Knowledge Graph Construction via Dynamic Schema Induction and Evolution-Intent Assessment](260320_DIAL_KG_Schema_Free_Incremental_Knowledge_Graph_Construction.md) · 260320
- **prev** [OntoKG: Ontology-Oriented Knowledge Graph Construction with Intrinsic-Relational Routing](260403_OntoKG_Ontology_Oriented_KG_Construction_Intrinsic_Relational_Routing.md) · 260403
- **prev** [Beyond Predefined Schemas: TRACE-KG for Context-Enriched Knowledge Graphs from Complex Documents](260403_TRACE_KG_Text_Driven_Schema_Context_Enriched_Knowledge_Graphs.md) · 260403
