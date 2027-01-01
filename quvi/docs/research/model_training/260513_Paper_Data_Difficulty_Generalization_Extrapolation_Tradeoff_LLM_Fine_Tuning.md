# Data Difficulty and the Generalization-Extrapolation Tradeoff in LLM Fine-Tuning

**Source** ICML 2026 · 2026-05-13 · [original](https://arxiv.org/abs/2605.12906) · Siyuan Liu (IIIS, Tsinghua University), Tinghong Chen (College of AI, Tsinghua University and Shanghai Qi Zhi Institute), Xinghan Li (IIIS, Tsinghua University), Yifei Wang (Amazon AGI SF Lab), Jingzhao Zhang (IIIS, Tsinghua University and Shanghai Qi Zhi Institute)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Systematically analyzes how **data difficulty** affects performance in LLM supervised fine-tuning. The core claim is **"there is no universally optimal difficulty level; for a fixed data budget an optimal data difficulty exists, and it shifts toward harder examples as the budget increases."** The paper's framing is *reconciliatory* — it opens from the observation that the literature genuinely disagrees (some say prune easy data, some say stay close to the base distribution, some say intermediate wins) and argues that data size is the under-explored variable that resolves the contradiction. The authors explain the mechanism through the interaction of the **in-distribution generalization gap** and the **extrapolation gap**, evidenced by controlled synthetic experiments on **iGSM** and formalized by a two-gap PAC-Bayesian upper bound. ⚠️ **The theory's status is weaker than the record implied**: the paper states the bound "does not imply that harder data must inherently increase the KL term. **Our use of the bound is therefore interpretive**" — it decomposes and explains, it does not derive `d* = f(N)`. A **second axis the record omitted entirely**: difficulty is *relative to base-model capability*, so a stronger base model also shifts the optimum toward harder data.

## Progression
- **peer** [A Risk Decomposition Framework for Pre-Hoc Fine-Tuning Prediction](260616_Paper_A_Risk_Decomposition_Framework_For_Pre_Hoc_Fine_Tuning_Prediction.md) · 260616
- **see also** [Learning to Adapt SFT Data for Better Reasoning Generalization](260526_Learning_To_Adapt_SFT_Data_For_Better_Reasoning_Generalization.md) · 260526 · [TuneAhead: Predicting Fine-tuning Performance Before Full Training Begins](260616_Paper_TuneAhead_Predicting_Fine_Tuning_Performance_Before_Full_Training_Begins.md) · 260616
- **theoretical_motivation** 「A Systematic Evaluation of Trajectory Data Curation for LoRA Fine-Tuning of Code Agents」 · 260719
