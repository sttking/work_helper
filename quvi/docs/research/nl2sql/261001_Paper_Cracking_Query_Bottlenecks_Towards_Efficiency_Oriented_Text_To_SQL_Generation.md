# Cracking Query Bottlenecks: Towards Efficiency-Oriented Text-to-SQL Generation

**Source** Proceedings of the ACM on Software Engineering (ISSTA 2026) · 2026-10-01 · [original](https://doi.org/10.1145/3832269) · Li Gang Lin, Yunfeng Shen, Lingfeng Bao (Zhejiang University of Technology), Rongxin Wu (Xiamen University), Yang Liu (Nanyang Technological University)
**Difficulty** L3 · **Verdict** CORE
**Source access** The ACM full text (CC-BY) returned 403 and no preprint was found, so this digest rests on the publisher abstract alone. Benchmark size, DBMS engine, metric definitions and per-model numbers are unverified.

## Abstract

Text-to-SQL research mostly scores whether a generated query is correct and ignores how efficiently it runs. EESQLBench evaluates both. Each natural-language question is paired with an expert-optimized SQL query that serves as the efficiency baseline. Six LLMs are scored with cost-based metrics, Cost Reachability (CR) and Acceptable Reachability at k (AR@k): four open models (SQLCoder, CodeLlama, DeepSeek-Coder, DeepSeek-R1) and two closed ones (GPT-5.2, Gemini-2.5-Pro). The authors report that current LLMs reach high correctness but struggle to produce efficient queries, that efficiency differs substantially between models, and that semantic correctness alone does not guarantee efficiency. They also catalogue recurring inefficiency patterns in LLM-generated SQL, such as missing access pruning and inefficient subquery logic.

## Progression
- **prev** [Cost-Aware Text-to-SQL: An Empirical Study of Cloud Compute Costs for LLM-Generated Queries](251226_Cost_Aware_Text_to_SQL_Cloud_Compute.md) · 251226 — observed cost and inefficiency patterns -> measured gap to an expert-optimized reference
- **peer** [SQL-RewriteBench: A Correctness-Gated, Full-Denominator Benchmark for Statement-Level SQL Rewriting [Experiment,Analysis & Benchmark]](../dba_agent/260710_Paper_SQL_RewriteBench_Correctness_Gated_Full_Denominator_Benchmark_Statement_Level_SQL_Rewriting.md) · 260710
- **see also** [Diff-SQL: SQL Efficiency Optimization via Patch Generation and Constraint Alignment](../dba_agent/260603_Paper_Diff_SQL_SQL_Efficiency_Optimization_Via_Patch_Generation_And_Constraint_Alignment.md) · 260603
