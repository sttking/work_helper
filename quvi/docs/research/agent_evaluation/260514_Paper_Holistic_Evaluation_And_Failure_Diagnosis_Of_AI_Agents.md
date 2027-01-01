# Holistic Evaluation and Failure Diagnosis of AI Agents

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.14865) · Netta Madvil, Gilad Dym, Alon Mecilati, Edo Dekel, Jonatan Liberman, Rotem Brazilay, Liron Schliesser, Max Svidlo, Shai Nir, Orel Shalom, Yaron Friedman, David Connack, Amos Rimon, Philip Tannor, Shir Chorev
**Difficulty** L3 · **Verdict** CORE

## Abstract

AI agent evaluation is limited along two lines. Outcome metrics tell only success/failure and not "why" it failed, while process-level approaches struggle to localize where in a long structured trace and which type of failure occurred. This paper proposes a holistic evaluation framework that combines top-down agent-level diagnosis with bottom-up span-level evaluation. By decomposing a trace into spans and evaluating each span independently, it scales regardless of length and also produces a per-verdict rationale. It set a new SOTA across **all** metrics on both GAIA and SWE-Bench of the TRAIL benchmark, with relative gains over the strongest prior baselines of up to **+38% category F1, 3.5× localization accuracy, and 12.5× joint localization-categorization accuracy** — and it "leads in more error categories than any other evaluator."

🔑 **The claim the paper itself flags as the notable one**, absent from the earlier summary: the *same frontier model* performs several times better inside the framework than as a monolithic judge over the full trace. **GPT-5.4 localizes 2.8× more accurately on GAIA and 12× more accurately on SWE-bench** in-framework than as a single-pass judge — "demonstrating that the bottleneck is **methodology, not model capability**." That is a controlled comparison holding the model fixed, and it is stronger evidence for the architecture than any win over a differently-configured baseline.

**And the scaling result is empirical, not just architectural**: "As traces grow longer, **every prior baseline's localization accuracy degrades sharply or fails outright** while our framework's holds steady."

## Progression
- **see also** [Agent Error Dataset: Scaling 50,000 Error–Diagnosis Pairs for Failure Analysis and Error-Aware Post-Training](../model_training/260930_Paper_Agent_Error_Dataset_Scaling_50000_Error_Diagnosis_Pairs_For_Failure_Analysis_And_Error_Aware_Post_Training.md) · 260930
