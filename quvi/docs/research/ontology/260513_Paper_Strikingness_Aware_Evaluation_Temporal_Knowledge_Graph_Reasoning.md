# Strikingness-Aware Evaluation for Temporal Knowledge Graph Reasoning

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.13153) · Rikui Huang, Shengzhe Zhang, Wei Wei (corresponding)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/PersimmonZ1/RSMF (code **and** the released strikingness weights)

## Abstract

This paper points out that the test sets of Temporal Knowledge Graph (TKG) reasoning benchmarks are dominated by **trivial repetition**, which overestimates actual reasoning ability. It proposes **RSMF (Rule-based Strikingness Measuring Framework)**, which quantifies an event's strikingness by comparing its **expected occurrence against peer events derived from temporal rules**. Strikingness is then integrated **as a weighting factor** into metrics — Weighted MRR and Weighted Hits@k. Experiments on **four** TKG benchmarks reveal: (1) **all representative models perform worse as event strikingness increases**, (2) **path-based** methods excel on low-strikingness events while **representation-based** methods excel on high-strikingness events, and (3) a designed ensemble method's gains "stem from fitting trivial events rather than reasoning improvement". The authors argue the field should refocus on *predicting outstanding events*.

⚠️ *Three corrections to the earlier revision's rendering. The framework has a name (**RSMF**) it never gave. **Finding (1) was missing entirely** — the doc listed only the method dichotomy and the ensemble result, dropping the paper's first and most basic result. And "distinguish rare/complex events **from** routine events" describes a partition; strikingness is a **continuous value in [0,1]** used as a metric weight.*

## Progression
- **prev** [AdaTKG: Adaptive Memory for Temporal Knowledge Graph Reasoning](260508_Paper_AdaTKG_Adaptive_Memory_Temporal_Knowledge_Graph_Reasoning.md) · 260508
- **next** [SKG-Eval: Stateful Evaluation of Multi-Turn Dialogue via Incremental Semantic Knowledge Graphs](260515_Paper_SKG_Eval_Stateful_Multi_Turn_Dialogue_Evaluation_Incremental_Semantic_KG.md) · 260515
- **next** [SABET-QA: Temporal Knowledge Graph Question Answering](260820_Paper_SABET_QA_Temporal_Knowledge_Graph_Question_Answering.md) · 260820
