# Construct, Align, and Reason: Large Ontology Models for Enterprise Knowledge Management

**Source** arXiv preprint · 2026-01-18 · [original](https://arxiv.org/abs/2602.00029) · Yao Zhang (Yonyou AI Lab), Hongyin Zhu (Yonyou Network Technology Co., Ltd.) — a Chinese enterprise-software (ERP) vendor
**Difficulty** L2 · **Verdict** CORE

## Abstract
To address the limitations of multi-source heterogeneous data integration and semantic reasoning in enterprise-scale knowledge management, the paper proposes a unified construct-align-reason framework called the Large Ontology Model (LOM). It first builds a dual-layer enterprise ontology from a structured database and unstructured text and fuses it into a single comprehensive enterprise ontology. For instruction-aligned reasoning, it proposes a 3-stage training pipeline: (1) ontology instruction fine-tuning to improve structural understanding, (2) text-ontology grounding to strengthen node semantic encoding, and (3) multi-task instruction tuning + curriculum learning over ontology-language pairs to improve semantic reasoning and generation. On a self-built ontology reasoning benchmark, a 4B-parameter LOM achieves 89.47% accuracy and outperforms DeepSeek-V3.2 on complex graph reasoning.

## Progression
- **next** [Open Ontologies: Tool-Augmented Ontology Engineering with Stable Matching Alignment](260509_Open_Ontologies_Tool_Augmented_Engineering_Stable_Matching.md) · 260509
- **next** [Ontology-Amplified Distillation and Contextuality Auditing for Sovereign Enterprise Language Models: A Combined Proof-of-Mechanism and Negative-Results Method Study](../model_training/260711_Paper_Ontology_Amplified_Distillation_And_Contextuality_Auditing_For_Sovereign_Enterprise_Language_Models.md) · 260711 — enterprise ontology-grounding LOM prior; this uses ontology as distillation amplifier
