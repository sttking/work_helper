# The Fine-Tuning Trap: Evaluating Negative Transfer and the Role of PEFT in Sub-1B Mathematical Reasoning

**Source** arXiv preprint · 2026-06-05 · [original](https://arxiv.org/abs/2606.06920) · Rahul Nair, Chun Tao (independent; no institutional affiliation listed)
**Difficulty** L1 · **Verdict** CORE
- **Classification**: MSC 68T05, ACM I.2

## Abstract

Deploying a Small Language Model (SLM) on an edge device requires an efficient fine-tuning strategy that adapts it to new tasks without harming general capability.
**Whereas prior PEFT research approached the matter from the *efficiency* perspective of large models, this paper shows that in the sub-1B regime PEFT is *not an efficiency preference but a stability requirement*, via the negative-transfer phenomenon.**
The authors benchmark five sub-1B models (135M–1B) on mathematical reasoning and uncover a decisive vulnerability: **Full Fine-Tuning (Full FT) actively harms the performance of models under 300M, often dropping accuracy below the zero-shot baseline.** Because of this "negative transfer," PEFT becomes not an efficiency option but a **stability requirement**. LoRA and Weight-Decomposed LoRA (DoRA) are broadly comparable, but their strengths diverge by task — DoRA is superior on complex reasoning (GSM8K), LoRA on pattern matching (OrcaMath). In particular, on an aligned model (Qwen2.5-0.5B) Full FT drives **SVAMP adversarial robustness to 0.00%** even while improving the in-distribution benchmarks. The threshold structure is explicit: Full FT collapses below **200M**, the stability cliff sits near **500M**, and Full FT **regains efficacy beyond 1B** — where it in fact beats both PEFT variants (OLMo-1B, Gemma-2B). Conclusion: make PEFT the default for aligned sub-1B models, and avoid Full FT on architectures under 500M to prevent catastrophic forgetting.

## Progression
- **rival** [Beyond LoRA vs. Full Fine-Tuning: Gradient-Guided Optimizer Routing for LLM Adaptation](260508_Paper_MoLF_Gradient_Guided_Optimizer_Routing_LLM_Adaptation.md) · 260508 — LoRA/Full routing (premised on both being valid) vs avoiding Full FT altogether below 1B
- **theoretical_motivation** [The Miranda Hypothesis: How Hamilton Poisoned Persona Evals](../agent_evaluation/260625_Blog_The_Miranda_Hypothesis_How_Hamilton_Poisoned_Persona_Evals.md) · 260625
