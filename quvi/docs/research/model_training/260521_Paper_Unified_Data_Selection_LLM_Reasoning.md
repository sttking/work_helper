# Unified Data Selection for LLM Reasoning

**Source** arXiv preprint · 2026-05-21 · [original](https://arxiv.org/abs/2605.22389) · Xiaoyuan Li, Wenjie Wang, Fuli Feng (**USTC**); Yubo Ma, Chengpeng Li, Yiyao Yu, Keqin Bao, Dayiheng Liu (**Alibaba Group**); Fengbin Zhu (**NUS**)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Training reasoning LLMs has applied different data-selection criteria for each stage — supervised fine-tuning (SFT), rejection fine-tuning (RFT), and reinforcement learning (RL). This paper proposes a single metric applicable to all three stages, **High-Entropy Sum (HES)**. HES quantifies reasoning quality by summing the entropy of only the top fraction (e.g., 0.5%) of highest-entropy tokens within each reasoning sample. HES is **training-free** — one forward pass, no gradients. **Using only the top-20% of data by HES already matches the full dataset** (31.34 vs 31.83 avg), while bottom-HES data is catastrophic (11.75). Less obvious and arguably more useful: **top-80% by HES beats the full set outright** (34.61 vs 31.83) — so HES is not only a compute-saving filter but a quality filter that removes actively harmful data. This enables unified data curation across SFT/RFT/RL.

## Progression
- **prev** [SUPERNOVA: Eliciting General Reasoning in LLMs with Reinforcement Learning on Natural Instructions](260409_SUPERNOVA_Eliciting_General_Reasoning_LLMs_Reinforcement_Learning_Natural_Instructions.md) · 260409
- **prev** [LESS: Selecting Influential Data for Targeted Instruction Tuning](240206_LESS_Selecting_Influential_Data_For_Targeted_Instruction_Tuning.md) · 240206 — Unified Data Selection replaces LESS gradient-influence with single-forward-pass entropy
- **next** [SFGA: A Statistics-First Gating Architecture with Adjudicative Escalation for Trustworthy SFT Data Procurement](260721_Paper_SFGA_A_Statistics_First_Gating_Architecture_With_Adjudicative_Escalation_For_Trustworthy_SFT_Data_Procurement.md) · 260721
- **see also** [Learning to Adapt SFT Data for Better Reasoning Generalization](260526_Learning_To_Adapt_SFT_Data_For_Better_Reasoning_Generalization.md) · 260526
- **peer** [Let Training Guide Selection: Online Synthetic Data Filtering via Real-Anchored Utility](260924_Paper_Let_Training_Guide_Selection_Online_Synthetic_Data_Filtering_Via_Real_Anchored_Utility.md) · 260924
