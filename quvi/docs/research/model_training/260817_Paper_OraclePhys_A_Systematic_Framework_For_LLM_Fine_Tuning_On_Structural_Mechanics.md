# OraclePhys: A Systematic Framework for LLM Fine-Tuning on Structural Mechanics

**Source** arXiv preprint · 2026-08-17 · [original](https://arxiv.org/abs/2608.17162) · Mingyu Li, Guorui Song, Jing Lin, Haoqian Wang — **University of Houston** / **Tsinghua University**
**Difficulty** L3 · **Verdict** CORE

## Abstract

"What a language model internalizes from fine-tuning is usually diagnosed after the fact. **We make it an experimental variable.**" OraclePhys has three parts: **OraclePhys-Bench**, an exactly-graded structural-mechanics testbed whose finite-element oracle scores every answer *and every counterfactual edit* — **no human labels, no LLM judging**; **OraclePhys-30K**, a supervision set of **seven answer forms over byte-identical structure descriptions**; and a controlled study across those seven forms and three verifier roles. Two findings. First, **the label's answer form — not its bit count — causally determines what fine-tuning teaches**: a ranking objective installs an out-of-distribution forward model where the untrained base sits at the guessing prior, a scalar objective at best a partial one, a boolean nothing detectable — and the vector–scalar gulf survives a second physics domain, a second model family, and a paraphrased evaluation surface. Second, **written or score-filtered answers install this capability while advantage-weighted scores (GRPO) raise reward yet leave the model statistically equivalent to its start** on held-out physics, within the recipes and budgets tested — "sufficing only for routing."

## Progression
- **peer** [Reasoning-Trace Collapse: Evaluating the Loss of Explicit Reasoning During Fine-Tuning](260520_Reasoning_Trace_Collapse_Loss_Explicit_Reasoning_During_Fine_Tuning.md) · 260520 · [On the Role of Reasoning Patterns in the Generalization Discrepancy of Long Chain-of-Thought Supervised Fine-Tuning](260402_Reasoning_Patterns_Long_CoT_SFT_Generalization.md) · 260402
