# Learning to Fine-tune Foundation Models under Resource Limitations

**Source** arXiv preprint (cs.LG) · 2026-07-12 · [original](https://arxiv.org/abs/2607.10694) · Thomas Tsouparopoulos, Iordanis Koutsopoulos — **Department of Informatics, Athens University of Economics and Business**, Greece
**Difficulty** L2 · **Verdict** CORE

## Abstract

The paper studies **optimal continual fine-tuning of a pre-trained Foundation Model deployed on a resource-limited device**. At each time slot a new batch of training data arrives and a controller faces a binary choice: **fine-tune now** and pay a compute cost, or **do not fine-tune and discard the batch**. After the decision, the current model's performance is measured on an application-specific metric (e.g., classification accuracy). The objective is to **learn a policy that decides *when* to fine-tune** on a single task (e.g., sentiment analysis) under a finite compute budget — reframing continual fine-tuning from the crowded "how to avoid forgetting / how to adapt cheaply" mechanism axis onto a **learned decision-timing axis**: the honest question of whether spending the resource on a weight update is worth it at this moment at all.

Two qualifiers on the headline numbers, both from the abstract itself: the method "consistently outperforms fine-tuning approaches **with the same compute budget** by more than 4% in terms of accuracy" — the comparison is against equal-budget baselines, not against unconstrained ones — and the "97% of full-parameter fine-tuning accuracy while requiring only 25% of the fine-tuning steps" corresponds in the body to coming "**within 2.4%** of the always-FT baseline" (89.2 vs 91.6).

## Progression
- **prev** [Replaying pre-training data improves fine-tuning](260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md) · 260305 — continual-FT origin (per-step data recipe); complementary to accept/skip trigger
- **peer** [Fine-Tuning Regimes Define Distinct Continual Learning Problems](260423_Fine_Tuning_Regimes_Define_Distinct_Continual_Learning_Problems.md) · 260423
