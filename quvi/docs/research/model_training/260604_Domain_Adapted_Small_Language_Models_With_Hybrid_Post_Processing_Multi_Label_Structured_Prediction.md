# Domain-Adapted Small Language Models with Hybrid Post-Processing: Achieving Cost-Efficient, Low-Latency Multi-Label Structured Prediction via LoRA Fine-Tuning on Scarce Data

**Source** arXiv preprint · 2026-06-04 · [original](https://arxiv.org/abs/2606.05781) · Srinivasan Manoharan, Dilipkumar Nallusamy, Sachin Kumar, Haifeng Wu (**PayPal Inc**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Using frontier LLMs for domain-specialized structured evaluation tasks carries large latency·cost·data privacy overhead. This paper presents a hybrid framework combining a **fine-tuned SLM (LLaMA 3.1 8B, only 2.05% trainable parameters via LoRA) + a deterministic rule-based post-processing layer**. Trained on just **219 curated examples**, it is applied to multi-label compliance evaluation of conversation transcripts across 18 heterogeneous output fields. On a blind evaluation over 53 unseen production transcripts, it achieves **100% JSON structural validity, 83.0% human-validated overall accuracy, and 100% accuracy on the most critical classification field**. It formalizes the hybrid neural-symbolic decomposition and introduces **targeted hard-negative augmentation** that boosts performance at critical decision boundaries. On a single NVIDIA A100, inference takes about **2 seconds** (2-5x faster than frontier-model APIs), at a cost of **$0.013** per evaluation (a **46-76% cost reduction** versus proprietary $0.025-$0.055).

## Progression
- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617 — The origin of the LoRA technique
- **rival** [Your Fine-Tuned Model Is Tech Debt: A 50x ROI House of Cards](260820_Blog_Your_Fine_Tuned_Model_Is_Tech_Debt_A_50x_ROI_House_Of_Cards.md) · 260820 — same task shape — bounded structured classification on a tuned small model — argued from the technique side rather than the lifecycle-cost side
