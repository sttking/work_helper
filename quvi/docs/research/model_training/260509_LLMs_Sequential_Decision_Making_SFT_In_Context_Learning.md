# Large Language Models for Sequential Decision-Making: Improving In-Context Learning via Supervised Fine-Tuning

**Source** arXiv preprint · 2026-05-09 · [original](https://arxiv.org/abs/2605.09009) · Minmin Zhang, Sina Aghaei, Soroush Saghafian (all Harvard University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLM in-context learning (ICL) is powerful, but its sequential decision-making capability has not been sufficiently explored. This paper studies the ICL capability of LLMs in three settings — MDP, POMDP, and Ambiguous POMDP (APOMDP) — and supervised fine-tunes a pretrained LLM on **offline oracle-labeled trajectories** so that it performs few-shot decision-making. Theoretically, in the linear MDP it interprets the fine-tuned attention layer as a mechanism that **implicitly estimates the optimal Q-function** from in-context data, and derives an end-to-end suboptimality bound that separates in-context estimation error from training-length bias. Empirically, on synthetic MDP/POMDP/APOMDP it shows large optimality-gap reductions over ICL-only·random baselines, with especially strong effects in long-horizon·partially observed·model-ambiguous environments. It is significant for domains rich in offline data, such as healthcare.

## Progression
- **prev** [Beyond Reasoning: Reinforcement Learning Unlocks Parametric Knowledge in LLMs](260508_Paper_Beyond_Reasoning_RL_Unlocks_Parametric_Knowledge_LLMs.md) · 260508
