# SQLStructEval: Structural Evaluation of LLM Text-to-SQL Generation

**Source** arXiv preprint · 2026-04-08 · [original](https://arxiv.org/abs/2604.06736) · Yixi Zhou, **Fan Zhang**, Zhiqiao Guo (ShanghaiTech University) · Yu Chen, **Haipeng Zhang** (The University of Tokyo) · Preslav Nakov, Zhuohan Xie (MBZUAI)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Even when LLM-based Text-to-SQL systems achieve high execution accuracy on benchmarks, the **structural reliability** of the generated SQL is not separately verified. **Where [DAB(260321)](260321_Data_Agent_Benchmark_DAB.md) added ELT-pipeline-level evaluation to the NL-15 family, SQLStructEval extends the evaluation axis to SQL structure itself via canonical AST comparison, quantifying structural variation caused by surface variation such as paraphrasing and recovering consistency through a structured generation pipeline.** SQLStructEval proposes a framework that analyzes SQL program structure through a canonical abstract syntax tree (AST) representation. On the Spider benchmark, recent LLMs generate structurally diverse queries for the same input even when the execution results are correct, and exhibit structural changes under superficial variations such as paraphrasing. The paper demonstrates that structured generation via a compile-style pipeline improves both accuracy and consistency, and argues that structural reliability should carry greater weight in evaluation.

## Progression
- **prev** [Can AI Agents Answer Your Data Questions? A Benchmark for Data Agents](260321_Data_Agent_Benchmark_DAB.md) · 260321
- **prev** [LLM NL2SQL Robustness: Surface Noise vs. Linguistic Variation in Traditional and Agentic Settings](260317_NL2SQL_Robustness_Surface_Noise_Vs_Linguistic_Variation.md) · 260317
- **next** [Agent-Agnostic Evaluation of SQL Accuracy in Production Text-to-SQL Systems](260430_STEF_Agent_Agnostic_Evaluation_SQL_Accuracy_Production_Text_to_SQL.md) · 260430
- **next** [Anatomy of a Query: W5H Dimensions and FAR Patterns for Text-to-SQL Evaluation](260507_Paper_Anatomy_Of_A_Query_W5H_FAR_Patterns_Text_To_SQL_Evaluation.md) · 260507
- **peer** [SQL-RewriteBench: A Correctness-Gated, Full-Denominator Benchmark for Statement-Level SQL Rewriting [Experiment,Analysis & Benchmark]](../dba_agent/260710_Paper_SQL_RewriteBench_Correctness_Gated_Full_Denominator_Benchmark_Statement_Level_SQL_Rewriting.md) · 260710
