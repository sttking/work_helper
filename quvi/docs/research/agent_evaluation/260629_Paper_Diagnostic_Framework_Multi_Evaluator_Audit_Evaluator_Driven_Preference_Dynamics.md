# A Diagnostic Framework and Multi-Evaluator Audit of Evaluator-Driven Preference Dynamics in Self-Adapting LLM Agents

**Source** arXiv preprint · 2026-06-29 · [original](https://arxiv.org/abs/2606.29719) · Zewen Liu (affiliation not stated on arXiv page)
**Difficulty** L2 · **Verdict** KEEP

## Abstract
Measurements of proprietary LLM evaluators can become invalid within weeks — the paper documents one such case and provides the diagnostic framework to detect it. It introduces EPC, comprising the Multimodal Preference Collapse Index (MPCI), an evaluator-indexed coupling matrix, and Jensen-Shannon divergence (JSD), applied across eight experimental conditions (N=112 main + N=10 ablation = 122 unique repetitions, all reported). Coupling coefficients range from 0.00 to 1.18 across per-condition means (CV ≈ 0.9, n=8). Four conditions show strong coupling (N=36; GPT-4o May, GPT-4o-mini, Qwen3.7-plus, DashScope 30r); four collapse to near-zero (N=76; GPT-4o June, qwen-plus N=30, symmetric LR, DeepSeek self-eval). The May-to-June GPT-4o drift — an N=8 re-replication that *inverts the study's own conclusion* — is the most informative measurement: a diagnostic instrument detecting its own instability demonstrates the fragility it was designed to measure. Self-evaluation (97% zero, JSD=0.003) consistently collapses, though floor effects are possible. Output-format confound analysis finds per-strategy aggregate ρ=0.89 but per-instance ρ=0.219 (p=0.093). The finding is not any single coupling magnitude but the *pattern of version-conditional instability* that makes single-snapshot evaluator studies unreliable.

## Progression
- **prev** [Self-Preference Bias in LLM-as-a-Judge](241029_Paper_Self_Preference_Bias_In_LLM_As_A_Judge.md) · 241029 — static self-preference made temporally non-stationary via version drift
- **prev** [Justice or Prejudice? Quantifying Biases in LLM-as-a-Judge](241003_Paper_Justice_Or_Prejudice_Quantifying_Biases_In_LLM_As_A_Judge.md) · 241003 — snapshot bias taxonomy vs coupling instability
- **peer** 「Contagion Networks: Evaluator Bias Propagation in Multi-Agent LLM Systems」 · 260618 · [Measuring Harness-Induced Belief Divergence in Multi-Step LLM Agents](260705_Paper_Measuring_Harness_Induced_Belief_Divergence_Multi_Step_LLM_Agents.md) · 260705
- **see also** [LLM Evaluators Recognize and Favor Their Own Generations](240415_Paper_LLM_Evaluators_Recognize_And_Favor_Their_Own_Generations.md) · 240415 · [General Agent Evaluation](260226_General_Agent_Evaluation.md) · 260226
