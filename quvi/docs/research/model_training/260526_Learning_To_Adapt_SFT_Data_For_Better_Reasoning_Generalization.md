# Learning to Adapt SFT Data for Better Reasoning Generalization

**Source** arXiv preprint · 2026-05-26 · [original](https://arxiv.org/abs/2605.26924) · Lisong Sun, Li Wang, Chen Zhang, Jinyang Wu, Kui Zhang, Tianhao Peng, Wenjun Wu (affiliations not stated, low_confidence)
**Difficulty** L3 · **Verdict** KEEP

## Abstract

Doing SFT directly on expert (or strong-teacher) data can actually **hurt generalization** when that data distribution diverges from the target model's own distribution. This paper proposes **DART (Data Adaptation for Reasoning Tuning)** — it treats SFT dataset adaptation itself as an optimization problem and trains a **mapper model** with RL to transform the original SFT data into **model-adapted supervision** aligned with the target model's distribution and learning preferences. Doing SFT on the transformed data improves generalization, is more training-efficient than direct RL, and outperforms standard SFT.

## Progression
- **peer** [On the Role of Reasoning Patterns in the Generalization Discrepancy of Long Chain-of-Thought Supervised Fine-Tuning](260402_Reasoning_Patterns_Long_CoT_SFT_Generalization.md) · 260402
- **see also** [Data Difficulty and the Generalization-Extrapolation Tradeoff in LLM Fine-Tuning](260513_Paper_Data_Difficulty_Generalization_Extrapolation_Tradeoff_LLM_Fine_Tuning.md) · 260513 · [Unified Data Selection for LLM Reasoning](260521_Paper_Unified_Data_Selection_LLM_Reasoning.md) · 260521
