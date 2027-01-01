# BoostLLM: Boosting-inspired LLM Fine-tuning for Few-shot Tabular Classification

**Source** arXiv · 2026-05-07 · [original](https://arxiv.org/abs/2605.06117) · Yi-Siang Wang, Kuan-Yu Chen, Yu-Chen Den, Darby Tien-Hao Chang
**Difficulty** L2 · **Verdict** CORE

## Abstract

The authors propose **BoostLLM**, which transplants boosting's multi-round residual optimization into LLM fine-tuning. Parameter-efficient fine-tuning (PEFT) adapters are trained sequentially as weak learners — each round's adapter is trained on the residual accumulated up to the previous round. The input encloses the decision-tree path in structured form alongside the raw features, and the analysis shows that the path view serves as a structured teacher in the early training steps before the model shifts toward feature-based representations. On few-shot tabular classification it shows consistent improvement over standard fine-tuning, and in small-model, low-data settings it achieves performance comparable to XGBoost and GPT-4o.

## Progression
- **rival** [Introducing TabFM: A zero-shot foundation model for tabular data](260630_Blog_Introducing_TabFM_Zero_Shot_Foundation_Model_Tabular_Data.md) · 260630 — few-shot LLM fine-tune vs zero-shot tabular foundation model
