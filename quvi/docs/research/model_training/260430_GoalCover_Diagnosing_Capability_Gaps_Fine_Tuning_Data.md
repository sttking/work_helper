# Diagnosing Capability Gaps in Fine-Tuning Data

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.27547) · Saeid Asgari Taghanaki, Rakshanda Agarwal, Bruce Sun et al.
**Difficulty** L3 · **Verdict** CORE

## Abstract
Domain-specific fine-tuning needs a training dataset that spans the target capabilities, but identifying "which capabilities are missing from the data" before running expensive fine-tuning is an unsolved problem. GoalCover is a framework that (1) interactively decomposes a user's high-level goal into atomic, independently evaluable subgoals, (2) assigns each training sample an LLM-based alignment score against every subgoal, and (3) surfaces missing capabilities by automatically analyzing the explanations of low-scoring samples. Validation 1: in controlled corruption experiments across three domains — medical QA, legal summarization, and code generation — the target subgoal degraded by 25.6% on average vs 2.1% for non-target subgoals (Cohen's d=1.24), showing that GoalCover precisely isolates the scope of impact. Validation 2: in a financial-summarization RFT task (Qwen-3-14B), training on GoalCover-filtered data improved the LLM-judge reward from 3.77 → 4.12, and the combination of filtered data + goal-conditioned synthetic samples peaked at 4.20.

## Progression
- **prev** [Designing synthetic datasets for the real world: Mechanism design and reasoning from first principles](260416_blog_google_simula_synthetic_datasets_first_principles.md) · 260416
- **next** [CRAFT: Clustering Rubrics to Diagnose Weak LLM Capabilities and Generate Targeted Fine-Tuning Data](260717_Paper_CRAFT_Clustering_Rubrics_To_Diagnose_Weak_LLM_Capabilities_And_Generate_Targeted_Fine_Tuning_Data.md) · 260717 — capability-gap diagnosis for FT data
