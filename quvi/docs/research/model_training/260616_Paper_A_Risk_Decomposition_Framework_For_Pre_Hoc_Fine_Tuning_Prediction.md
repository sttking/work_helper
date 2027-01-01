# A Risk Decomposition Framework for Pre-Hoc Fine-Tuning Prediction

**Source** arXiv preprint · 2026-06-16 · [original](https://arxiv.org/abs/2606.17649) · Yuxiang Luo, Chen Wang, Nan Tang (corresponding) — **The Hong Kong University of Science and Technology (Guangzhou)**. The record said affiliations were unlisted
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper formulates the problem of predicting performance *before* committing compute to LLM fine-tuning as a **stochastic estimation problem under information constraints**. It decomposes the prediction risk into two parts: (1) an **intrinsic limit** — "the residual uncertainty that remains **even with full access to the optimization trajectory**" — and (2) **reducible optimization variance**, the excess uncertainty from observing only a finite prefix of that trajectory. It then proves that optimization variance "admits a **necessary lower bound on its decay rate**, implying fundamental constraints on how quickly uncertainty dissipates, **regardless of the predictor used**," derives a budget-optimal probing principle from that, and organizes tasks into a **predictability phase diagram** with three regimes — **Static-Sufficient**, **Dynamic-Critical**, **Noise-Dominant** — validated on synthetic and real benchmarks.

⚠️ **The record inverted the paper's central theorem.** It wrote `OptimizationVariance(b) ≤ bound(b)` — an *upper* bound, which would be a guarantee that probing works. The paper proves the opposite direction: **`V_opt(c) ≳ K·c^{−α}`**, a *lower* envelope. The result is pessimistic by design — "uncertainty cannot vanish arbitrarily fast and… pre-hoc prediction is inherently a problem of **budget allocation with diminishing returns**." Nothing here promises that probing converges; it proves that it cannot converge quickly.

⚠️ **The paper is candid that the decomposition itself is not the contribution.** Proposition 4.1 "follows directly from the **law of total variance**" and "plays a **purely organizational** role." The load-bearing results are Proposition 5.1 (the decay envelope), Theorem 6.1 (the stopping condition), and the phase diagram.

⚠️ The paper makes **no reference to a companion work** — TUNEAHEAD is not cited anywhere in it. That pairing is this collection's editorial judgment, not the authors' claim.

## Progression
- **peer** [Data Difficulty and the Generalization-Extrapolation Tradeoff in LLM Fine-Tuning](260513_Paper_Data_Difficulty_Generalization_Extrapolation_Tradeoff_LLM_Fine_Tuning.md) · 260513 · [TuneAhead: Predicting Fine-tuning Performance Before Full Training Begins](260616_Paper_TuneAhead_Predicting_Fine_Tuning_Performance_Before_Full_Training_Begins.md) · 260616
- **see also** [Analyzing the Effect of Noise in LLM Fine-tuning](260414_Analyzing_Effect_Of_Noise_In_LLM_Fine_Tuning.md) · 260414
