# FactGraph: Evaluating Factuality in Summarization with Semantic Graph Representations

**Source** NAACL 2022 · 2022-04-13 · [original](https://arxiv.org/abs/2204.06508) · Leonardo F. R. Ribeiro, Mengwen Liu, Iryna Gurevych, Markus Dreyer, Mohit Bansal (UKP Lab, TU Darmstadt; Amazon Alexa AI; UNC Chapel Hill)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/amazon-research/fact-graph

## Abstract

Despite advances in abstractive summarization, most approaches generate summaries that are not factually consistent with the source document, which greatly limits their trust and use in real applications. Prior work showed promising improvements in identifying factuality errors using text or dependency-arc entailment, but **did not consider the entire semantic graph simultaneously.** To address this, the authors propose **FactGraph**, which decomposes the document and summary into structured meaning representations (MR). The MR describes the core semantic concepts and the relations among them, condenses the main content of the document and summary into a canonical form, and reduces data sparsity. FactGraph encodes these graphs with a **graph encoder augmented by a structure-aware adapter** that captures concept interactions based on graph connectivity, and uses this together with the text representation from an **adapter-based text encoder**. Across several factuality-evaluation benchmarks, FactGraph outperformed prior approaches by **up to 15%**. Furthermore, it improved content-verifiability-error identification and **better captured subsentence-level factual inconsistency.**

## Progression
- **prev** [Smatch: an Evaluation Metric for Semantic Feature Structures](130804_Paper_Smatch_Evaluation_Metric_For_Semantic_Feature_Structures.md) · 130804 — Smatch AMR graph-match(2013) → FactGraph AMR factuality(2022)
- **next** [GraphEval: A Knowledge-Graph Based LLM Hallucination Evaluation Framework](240715_Paper_GraphEval_Knowledge_Graph_Based_LLM_Hallucination_Evaluation_Framework.md) · 240715 — Lineage: AMR-graph factuality (2022) → LLM-output→KG hallucination (2024)
- **peer** [FActScore: Fine-grained Atomic Evaluation of Factual Precision in Long Form Text Generation](230523_Paper_FActScore_Fine_Grained_Atomic_Evaluation_Factual_Precision_Long_Form_Text_Generation.md) · 230523 · [AlignScore: Evaluating Factual Consistency with a Unified Alignment Function](230526_Paper_AlignScore_Evaluating_Factual_Consistency_Unified_Alignment_Function.md) · 230526
