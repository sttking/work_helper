# When "Better" Prompts Hurt: Evaluation-Driven Iteration for LLM Applications

**Source** arXiv preprint · 2026-01-29 · [original](https://arxiv.org/abs/2601.22025) · Daniel Commey
**Difficulty** L1 · **Verdict** KEEP

## Abstract

LLM outputs are stochastic and sensitive to prompt changes, making traditional software testing paradigms hard to apply. The author proposes a four-stage Define-Test-Diagnose-Fix workflow and a Minimum Viable Evaluation Suite (MVES) framework. Key finding from local experiments with Llama 3 and Qwen models: a generic "improved" prompt drops **extraction 100%→90%** and **RAG compliance 93.3%→80%** — even as instruction-following improves. This shows that a "better" prompt is not simultaneously better across all dimensions.

**Scope note (added on verification):** the eye-catching title experiment is only §12 of a **14-section evaluation handbook**. The bulk of the paper is a practitioner synthesis — a seven-dimension quality taxonomy, a comparison of evaluation methods by correlation/cost/latency, an LLM-as-judge failure-mode catalogue with magnitudes, RAG evaluation (RAGAS), case studies, and a production monitoring protocol. Reading it as "a paper about one prompt experiment" understates it substantially. The author states six contributions: (1) the MVES tiered framework, (2) an evaluation-method synthesis with correlation/cost/timing, (3) the quality taxonomy, (4) the LLM-as-judge failure-mode analysis, (5) actionable checklists for test design/metrics/rubrics/monitoring, and (6) the original prompt experiments.

## Progression
- **next** [Contexting as Recommendation: Evolutionary Collaborative Filtering for Context Engineering](260515_Contexting_As_Recommendation_Evolutionary_Collaborative_Filtering_Context_Engineering.md) · 260515 — Better Prompts Hurt empirically shows no universal-best prompt exists; Contexting as Recommendation answers with instance-level context routing
- **next** [TextReg: Mitigating Prompt Distributional Overfitting via Regularized Text-Space Optimization](260520_Paper_TextReg_Mitigating_Prompt_Distributional_Overfitting_Regularized_Text_Space.md) · 260520
- **peer** [Textual Gradients are a Flawed Metaphor for Automatic Prompt Optimization](251215_Paper_Textual_Gradients_Flawed_Metaphor_Automatic_Prompt_Optimization.md) · 251215 · 「When Gradients Collide: Failure Modes of Multi-Objective Prompt Optimization for LLM Judges」 · 260525
