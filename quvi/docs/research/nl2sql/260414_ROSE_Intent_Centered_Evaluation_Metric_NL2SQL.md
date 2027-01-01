# ROSE: An Intent-Centered Evaluation Metric for NL2SQL

**Source** arXiv preprint · 2026-04-14 · [original](https://arxiv.org/abs/2604.12988) · Wenqi Pei*, Shizheng Hou*, Boyan Li*, Han Chen, Zhichao Shi, Yuyu Luo† (*equal contribution; †corresponding) — HKUST (Guangzhou) + National University of Singapore
**Difficulty** L2 · **Verdict** CORE
- **Code/data**: https://github.com/CedricPei/ROSE

## Abstract

**Following the line of work where [「Test Suite Accuracy」(201006)](201006_Test_Suite_Semantic_Evaluation_Text_to_SQL.md) and [「Benchmarks are Broken」(260118)](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) raised concerns about evaluation accuracy, this study proposes a robust evaluation metric.**

Pointing out the reliability limits of Execution Accuracy (EX), which is widely used in NL2SQL evaluation, this work proposes ROSE, an **intent-centered** evaluation metric. EX is sensitive to syntactic variation, ignores cases where a question admits multiple interpretations, and is easily misled by incorrect ground-truth SQL. ROSE adopts a reference-independent paradigm that evaluates not whether the generated SQL matches the ground-truth SQL, but **whether it answers the user's question**. It uses an adversarial Prover-Refuter cascade structure and, on the expert-aligned validation set ROSE-VEC (585 expert-annotated NL-SQL pairs), achieves the best agreement with human experts — **80.43% Cohen's Kappa with an o3 backbone vs. 56.70% for the next-best metric FLEX (nearly +24 points), and 25.56% for EX itself**. Through a large-scale re-evaluation of 19 NL2SQL methods on BIRD Mini-Dev, it derives four insights (base-model dominance, a widening EX↔ROSE gap over time, benchmark flaws as the driver of that gap, and fine-tuning as a stylistic-alignment effect that narrows it).

## Progression
- **prev** [Semantic Evaluation for Text-to-SQL with Distilled Test Suites](201006_Test_Suite_Semantic_Evaluation_Text_to_SQL.md) · 201006
- **prev** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118
- **next** [Agent-Agnostic Evaluation of SQL Accuracy in Production Text-to-SQL Systems](260430_STEF_Agent_Agnostic_Evaluation_SQL_Accuracy_Production_Text_to_SQL.md) · 260430
- **next** [Anatomy of a Query: W5H Dimensions and FAR Patterns for Text-to-SQL Evaluation](260507_Paper_Anatomy_Of_A_Query_W5H_FAR_Patterns_Text_To_SQL_Evaluation.md) · 260507
- **next** [Optimizing Query Decomposition for Reliable Validation](261116_Paper_Optimizing_Query_Decomposition_For_Reliable_Validation.md) · 261116 — ROSE has an LLM judge whether the whole SQL answers the question without a reference; DecoVal keeps the reference-free LLM validator and hands it equivalent blocks with their own sub-questions, raising recall 7.0-16.9pp across three LLMs
- **rival** [TraceSQL: Traceable Answerability Estimation for Reference-Free Text-to-SQL Verification](260818_Paper_TraceSQL_Traceable_Answerability_Estimation_For_Reference_Free_Text_To_SQL_Verification.md) · 260818 — same reference-free verification spot; ROSE uses adversarial Prover-Refuter reasoning, TraceSQL a learned model over named features
- **peer** [When Retrieval Metrics Mislead: Measuring Policy Signal in Long-Horizon Tool-Use Agents](../agent_evaluation/260622_Paper_When_Retrieval_Metrics_Mislead_Measuring_Policy_Signal_In_Long_Horizon_Tool_Use_Agents.md) · 260622
- **see also** [Bounded Semantic Planning and Deterministic Compilation for Reliable Enterprise Text-to-SQL](260817_Paper_Bounded_Semantic_Planning_And_Deterministic_Compilation_For_Reliable_Enterprise_Text_To_SQL.md) · 260817
