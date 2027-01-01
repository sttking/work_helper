# Fine-Tuning Without Forgetting via Loss-Adaptive Learning Rates

**Source** arXiv preprint · 2026-05-19 · [original](https://arxiv.org/abs/2605.20005) · Parjanya Prajakta Prashant, Jiongli Zhu, Aldan Creo, Babak Salimi
**Difficulty** L3 · **Verdict** CORE

## Abstract
LLM fine-tuning entails catastrophic forgetting, in which the base model loses its general capabilities while acquiring a new task. This paper shows that per-step forgetting is bounded by a term dominated by **learning rate × √(current training loss)** (plus a second-order `η²L` term), and therefore diagnoses high-loss batches as the chief culprit of forgetting. From this diagnosis it proposes **FINCH** — a loss-adaptive learning-rate schedule that lowers the learning rate on high-loss batches and raises it as the model converges, leaving the fine-tuning objective untouched so that difficult tokens still contribute to learning. Across Qwen3-4B-Instruct and Llama-3-8B on three fine-tuning tasks it achieves an average **93% reduction in forgetting** while matching standard fine-tuning's task accuracy, cuts the TruthfulQA degradation on Qwen3-4B by 5× (−13.9 → −2.6), reverses the HaluEval degradation (−9.8 → +3.3), and **partially** — not fully — preserves confidence calibration (Brier +14.7 → +9.1).

## Progression
- **prev** [Grow, Don't Overwrite: Fine-tuning Without Forgetting](260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md) · 260309
- **prev** [On Catastrophic Forgetting in Low-Rank Decomposition-Based Parameter-Efficient Fine-Tuning](260310_Catastrophic_Forgetting_Low_Rank_PEFT.md) · 260310
- **prev** [Low-Rank Adaptation Reduces Catastrophic Forgetting in Sequential Transformer Encoder Fine-Tuning: Controlled Empirical Evidence and Frozen-Backbone Representation Probes](260329_Low_Rank_Adaptation_Reduces_Catastrophic_Forgetting.md) · 260329
- **peer** [Reasoning-Trace Collapse: Evaluating the Loss of Explicit Reasoning During Fine-Tuning](260520_Reasoning_Trace_Collapse_Loss_Explicit_Reasoning_During_Fine_Tuning.md) · 260520
