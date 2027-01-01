# SQLyzr: A Comprehensive Benchmark and Evaluation Platform for Text-to-SQL

**Source** arXiv preprint (cs.DB) · 2026-04-23 · [original](https://arxiv.org/abs/2604.21214) · Sepideh Abedini, M. Tamer Özsu (**University of Waterloo**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**In the line where ["NL2SQL360" (240603)](240603_NL2SQL360_Dawn_Natural_Language_to_SQL.md) and ["NL2SQLBench" (260413)](260413_NL2SQLBench_Modular_Benchmarking_Framework.md) defined evaluation frameworks, this work adds quantitative analysis at the SQL syntax level.**

With the advent of LLMs, the performance of text-to-SQL models has improved dramatically and spread into real applications, but existing benchmarks rely on a single aggregate score, lack realistic settings, and fail to reveal per-query-type behavior in depth. SQLyzr is a comprehensive benchmark + evaluation platform that supports fine-grained query classification, error analysis, and workload augmentation, providing realistic evaluation through workload alignment with real SQL usage patterns and database scaling. Through a graphical interface, users can directly adjust evaluation settings and explore fine-grained reports; by complementing the limitations of existing benchmarks, it accelerates the iterative improvement of text-to-SQL models.

## Progression
- **prev** [NL2SQLBench: A Modular Benchmarking Framework for LLM-Enabled NL2SQL Solutions](260413_NL2SQLBench_Modular_Benchmarking_Framework.md) · 260413
- **prev** [The Dawn of Natural Language to SQL: Are We Fully Ready? (NL2SQL360)](240603_NL2SQL360_Dawn_Natural_Language_to_SQL.md) · 240603 — SQLyzr adds real-workload alignment + augmentation to NL2SQL360's static multi-axis evaluation
- **next** [Agent-Agnostic Evaluation of SQL Accuracy in Production Text-to-SQL Systems](260430_STEF_Agent_Agnostic_Evaluation_SQL_Accuracy_Production_Text_to_SQL.md) · 260430
- **next** [SynSQL: Synthesizing Relational Databases for Robust Evaluation of Text-to-SQL Systems](260429_SynSQL_Synthesizing_Relational_Databases_Robust_Evaluation_Text_to_SQL.md) · 260429
- **next** [PolySQL: Scaling Text-to-SQL Evaluation Across SQL Dialects via Automated Backend Isomorphism](260508_Paper_PolySQL_Scaling_Text_to_SQL_Evaluation_Across_SQL_Dialects.md) · 260508
