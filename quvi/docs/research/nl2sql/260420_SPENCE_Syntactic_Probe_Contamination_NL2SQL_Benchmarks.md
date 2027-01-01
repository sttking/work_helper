# SPENCE: A Syntactic Probe for Detecting Contamination in NL2SQL Benchmarks

**Source** arXiv preprint · 2026-04-20 · [original](https://arxiv.org/abs/2604.17771) · Mohammadtaher Safarzadeh, Hitesh Laxmichand Patel, Afshin Orojlooyjadid, Graham Horwood, Dan Roth (**Oracle AI**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper proposes **SPENCE** (*Syntactic Probing and Evaluation of NL2SQL Contamination Effects*), a framework that systematically verifies whether LLMs' NL2SQL benchmark performance has been inflated by training-data contamination. SPENCE **systematically generates syntactic paraphrases** of the natural-language questions in the *development splits* of 4 major NL2SQL datasets — Spider, SParC, CoSQL, and BIRD — and measures the change in execution accuracy (ΔAccuracy) as a function of the divergence level. It quantifies rank sensitivity with Kendall's τ and bootstrap confidence intervals, and contrasts benchmark release dates against robustness trends. As a result, a **temporal gradient** is observed: older benchmarks such as Spider show strong negative values (high likelihood of leakage), while the recent BIRD benchmark shows minimal sensitivity, appearing largely uncontaminated.

**Two hedges the paper itself insists on, which the summary above flattens.** (1) The paper defines "contamination" **operationally**, not as proven leakage: *"behavior consistent with memorization or near-memorization of benchmark instances due to prior exposure — characterized by unusually high stability at small syntactic distances coupled with sharp degradation as structural divergence increases — rather than general compositionality failure."* (2) The body abstract is weaker than the arXiv listing abstract quoted above: it says BIRD *"shows substantially weaker rank sensitivity"* and that the findings *"suggest that syntactic-probing evaluations can help identify contamination-like behavior"* — not that BIRD is clean. The paper's own limitations then state outright that **the temporal gradient is correlational**.

## Progression
- **prev** [SQaLe: A Large Text-to-SQL Corpus Grounded in Real Schemas](251216_SQaLe_Large_Text_to_SQL_Corpus.md) · 251216
- **next** [SynSQL: Synthesizing Relational Databases for Robust Evaluation of Text-to-SQL Systems](260429_SynSQL_Synthesizing_Relational_Databases_Robust_Evaluation_Text_to_SQL.md) · 260429
- **peer** [Stop Evaluating Models Like It's the 50s](../agent_evaluation/260712_Blog_Stop_Evaluating_Models_Like_Its_The_50s_Psychometrics_IRT.md) · 260712
- **see also** [Automated Benchmark Auditing for AI Agents and Large Language Models](../agent_evaluation/260525_Automated_Benchmark_Auditing_For_AI_Agents_And_Large_Language_Models.md) · 260525
