# ReViSQL: Achieving Human-Level Text-to-SQL

**Source** arXiv preprint · 2026-03-20 · [original](https://arxiv.org/abs/2603.20004) · Yuxuan Zhu, Tengjun Jin, Yoojin Choi, Daniel Kang
**Difficulty** L2 · **Verdict** CORE

## Abstract

**[Arctic-Text2SQL-R1 (250522)](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md)'s simple execution-reward GRPO progression was oriented toward shrinking model scale; this work instead focuses on data quality, achieving 93.2% by training RLVR on 2.5k expert-corrected examples — the first case of responding with RLVR to the annotation-error problem raised by ["Benchmarks are Broken" (260118)](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md).**

It shows that achieving human-level performance in Text-to-SQL stems not from additional architectural complexity but from **clean training data**. ReViSQL applies **reinforcement learning with verifiable rewards (RLVR)** to **BIRD-Verified**, a 2.5k-instance dataset built from BIRD Train through a correction-and-verification workflow staffed by SQL experts. Verbatim from the abstract:

> "We identified and corrected data errors in **61.1% of a subset of BIRD Train**. By training on BIRD-Verified, we show that **improving data quality alone boosts the single-generation accuracy by 8.2–13.9%** under the same RLVR algorithm. To further enhance performance, ReViSQL performs **inference-time scaling via execution-based reconciliation and majority voting**… On an expert-verified **BIRD Mini-Dev** set, **ReViSQL-235B-A22B achieves 93.2%** execution accuracy, exceeding the **proxy human-level accuracy (92.96%)** and outperforming the prior open-source SOTA method by **9.8%**. Our lightweight **ReViSQL-30B-A3B matches the prior SOTA at a 7.5× lower per-query cost.**"

⚠️ **Three qualifiers the doc dropped, each of which weakens the headline:**

1. **93.2% is on an expert-verified BIRD *Mini-Dev* subset**, not the full BIRD dev or test set. The comparison target is a **proxy** human-level figure of 92.96%, and the margin is 0.24pp.
2. **The human-level result is a 235B model** (Qwen3-235B-A22B MoE). The doc's summary — "suggesting that human-level Text-to-SQL is possible without a large-scale model" — inverts this. The small **30B-A3B does not reach human level**; it *matches prior SOTA* at 7.5× lower cost. Two different claims about two different models.
3. **RLVR on clean data is not sufficient.** Reaching 93.2% also requires inference-time scaling (execution-based reconciliation + majority voting). "Data quality over architectural complexity" is the paper's thesis, but the system still runs a multi-candidate inference pipeline.

## Progression
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522
- **prev** [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125
- **prev** [Beyond Static Pipelines: Learning Dynamic Workflows for Text-to-SQL (SquRL)](260217_Beyond_Static_Pipelines_SquRL.md) · 260217
- **prev** [SQL-ASTRA: Alleviating Sparse Feedback in Agentic SQL via Column-Set Matching and Trajectory Aggregation](260317_SQL_ASTRA_Alleviating_Sparse_Feedback_Agentic_SQL.md) · 260317
- **prev** [Measuring progress toward AGI: A cognitive framework](../foundations/260317_blog_measuring_progress_toward_agi_cognitive_framework_deepmind.md) · 260317
- **prev** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118
- **next** [ELT-Bench-Verified: Benchmark Quality Issues Underestimate AI Agent Capabilities](260331_ELT_Bench_Verified_Benchmark_Quality_Issues_Underestimate_AI_Agent_Capabilities.md) · 260331
- **next** [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506
- **see also** [AV-SQL: Decomposing Complex Text-to-SQL Queries with Agentic Views](260408_AV_SQL_Decomposing_Complex_Text_to_SQL_Agentic_Views.md) · 260408
