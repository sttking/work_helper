# CRAFT: Clustering Rubrics to Diagnose Weak LLM Capabilities and Generate Targeted Fine-Tuning Data

**Source** arXiv preprint · 2026-07-17 · [original](https://arxiv.org/abs/2607.16122) · Vipul Gupta, Zihao Wang, Razvan-Gabriel Dumitru, MohammadHossein Rezaei, Aakash Sabharwal, Yunzhong He (all **Scale AI**)
**Difficulty** L3 · **Verdict** CORE

## Abstract
CRAFT reframes evaluation as the *generator of its own remediation*: an evaluation should not only measure current performance but tell you what to fix next and supply the post-training data to fix it. Most evaluation pipelines identify weak examples, topics, or categories, but leave the underlying *capability* failure implicit — they say *where* a model fails, not *why*. CRAFT converts any rubric-based evaluation dataset into a model-specific diagnosis of weak capabilities: it treats each grading criterion as a capability probe, extracts a capability description from every (prompt, rubric) pair, clusters those descriptions into a hierarchical capability tree, scores the target model at every node, and dynamically selects low-performing nodes across tree levels — at the granularity where each failure is clearest. The selected weak capabilities then direct the generation of targeted supervised fine-tuning (SFT) data. This closes the evaluation → post-training-data loop with the capability taxonomy *derived from the rubrics* rather than authored up front.

## Progression
- **prev** [Diagnosing Capability Gaps in Fine-Tuning Data](260430_GoalCover_Diagnosing_Capability_Gaps_Fine_Tuning_Data.md) · 260430 — capability-gap diagnosis for FT data
- **prev** [Optimsyn: Influence-Guided Rubrics Optimization for Synthetic Data Generation](260401_Optimsyn_Influence_Guided_Rubrics_Optimization_Synthetic_Data_Generation.md) · 260401 — rubric-driven synthetic data generation
