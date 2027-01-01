# Compress then Merge: From Multiple LoRAs into One Low-Rank Adapter

**Source** arXiv preprint · 2026-06-02 · [original](https://arxiv.org/abs/2606.03723) · Zhengbao He, Ruiqi Ding, Zhehao Huang, Ruikai Yang, Tao Li, Xiaolin Huang (corresponding) — **Shanghai Jiao Tong University** (Institute of Image Processing and Pattern Recognition, School of Automation and Intelligent Sensing; and Shanghai Key Laboratory of Flexible Medical Robotics). The record said affiliations were unstated
**Difficulty** L3 · **Verdict** CORE

## Abstract

Low-rank adaptation (LoRA) enables parameter-efficient specialization of foundation models, but when per-task adapters proliferate, capability becomes fragmented across many adapters, complicating reuse and deployment.
**Where prior work adjusts a *single* adapter to the situation, this paper targets the fragmentation of *multiple* per-task adapters: with Compress-then-Merge (CtM), which projects into shared r-dimensional subspaces before merging, it guarantees a rank-r LoRA by construction, consistently outperforms existing single-LoRA-output baselines across multiple models and tasks, and narrows the gap to full-parameter *merging* methods.** The problem studied is merging T LoRAs into a **single rank-r LoRA**. Existing **Merge-then-Compress (MtC)** pipelines treat the rank constraint as an afterthought: merge the adapters in the full parameter space, then compress the merged result to rank r via truncated SVD — but full-parameter merging may destroy the low-rank structure, so subsequent compression cannot recover an effective rank-r LoRA. This paper proposes the reversed pipeline **Compress-then-Merge (CtM)**, which enforces the rank-r bottleneck *before* merging: it computes shared r-dimensional subspaces **using only the LoRA weights** (no data), projects each adapter into those subspaces to obtain **r×r coordinates**, and then applies **standard merging rules in this reduced space**. CtM guarantees a rank-r LoRA by construction, avoiding post-hoc truncation, and enables efficient computation in the **core space** spanned by concatenated LoRA factors.

> ⚠️ CtM is a **wrapper**, not a standalone merge rule — the actual combination step is still TIES / DARE-TIES / Iso-C, just executed on the r×r coordinates instead of the full parameter space.

## Progression
- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617 — LoRA single adapter
- **peer** [Code2LoRA: Hypernetwork-Generated Adapters for Code Language Models under Software Evolution](260605_Paper_Code2LoRA_Hypernetwork_Generated_Adapters_Code_Language_Models_Software_Evolution.md) · 260605 · [Predicting Mergeability of Parameter-Efficient Fine-Tuning Updates](260617_Paper_Predicting_Mergeability_Of_Parameter_Efficient_Fine_Tuning_Updates.md) · 260617
