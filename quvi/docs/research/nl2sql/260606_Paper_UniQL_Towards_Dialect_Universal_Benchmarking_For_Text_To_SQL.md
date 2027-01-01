# UniQL: Towards Dialect-Universal Benchmarking for Text-to-SQL

**Source** arXiv preprint · 2026-06-06 · [original](https://arxiv.org/abs/2606.08018) · Jianling Gao, Chongyang Tao, Jiayuan Bai, Liu Yang, Xuanguang Pan, Jinrui Liu, Shihao Xing, Xiaohan Xu, Jie Liang, Shuai Ma (affiliation not stated)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Existing text-to-SQL benchmarks are SQLite-centric, making it hard to measure whether a model generalizes to heterogeneous SQL dialects. Real-world DB systems differ greatly in syntax, functions, type systems, and execution semantics, so the same natural-language intent requires a different SQL realization per dialect.
**Whereas [PolySQL (260508)](260508_Paper_PolySQL_Scaling_Text_to_SQL_Evaluation_Across_SQL_Dialects.md) proposed a cross-dialect *evaluation method* via transpile-free dual-execution, UniQL directly builds a *benchmark artifact* of 24,544 dialect-specific gold queries that align the same intent, schema, and data across 16 dialects.**
UniQL aligns executable SQL annotations in 16 SQL dialects to 1,534 natural-language questions (the BIRD dev set), producing 24,544 dialect-specific queries; because every dialect shares the same intent, an aligned schema, and identical DB contents, dialect generalization can be measured as the sole controlled variable. It is built via a hybrid pipeline of DB migration → SQL translation → execution-guided verification → iterative rule summarization → human validation, and experiments on open/closed-source LLMs show that current models are far from dialect-universal (best model averaging 54.63%) and that SQLite success barely transfers to other dialects.

## Progression
- **prev** [Can LLM Already Serve as A Database Interface? A Big Bench for Large-Scale Database Grounded Text-to-SQL (BIRD)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) · 230504 — UniQL ports the BIRD dev set (1,534 questions, 11 DBs) to 16 dialects
- **prev** [Cross-Dialect Generalization Without Retraining: Benchmarks and Evaluation of Schema-Derived Constrained Decoding for MLIR](260514_Paper_Cross_Dialect_Generalization_Without_Retraining_Schema_Derived_Constrained_Decoding_For_MLIR.md) · 260514
- **next** [SQL-RewriteBench: A Correctness-Gated, Full-Denominator Benchmark for Statement-Level SQL Rewriting [Experiment,Analysis & Benchmark]](../dba_agent/260710_Paper_SQL_RewriteBench_Correctness_Gated_Full_Denominator_Benchmark_Statement_Level_SQL_Rewriting.md) · 260710
- **next** [FlinkEval: A Synthetic Corpus for Evaluating Natural Language Interfaces to Streaming SQL](261112_Paper_FlinkEval_A_Synthetic_Corpus_For_Evaluating_Natural_Language_Interfaces_To_Streaming_SQL.md) · 261112 — UniQL ports BIRD across 16 relational dialects; FlinkEval moves the dialect axis to streaming semantics (event time, watermarks, changelog behaviour) that a relational port cannot express
- **peer** [PolySQL: Scaling Text-to-SQL Evaluation Across SQL Dialects via Automated Backend Isomorphism](260508_Paper_PolySQL_Scaling_Text_to_SQL_Evaluation_Across_SQL_Dialects.md) · 260508 · [Dial: A Knowledge-Grounded Dialect-Specific NL2SQL System](260308_Dial_Knowledge_Grounded_Dialect_Specific_NL2SQL.md) · 260308 · [TACO: A Benchmark for Open-Domain Text-to-SQL with Ambiguous and Cross-Database Queries](260612_Paper_TACO_Benchmark_Open_Domain_Text_To_SQL_Ambiguous_Cross_Database_Queries.md) · 260612
- **see also** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112
