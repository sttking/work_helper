# Benchmarking Text-to-Python against Text-to-SQL: The Impact of Explicit Logic and Ambiguity

**Source** arXiv · 2026-01-22 · [original](https://arxiv.org/abs/2601.15728) · Hangle Hu, Chenyu Hou, Bin Cao (Zhejiang University of Technology), Ruizhe Li (University of Aberdeen)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper proposes **BIRD-Python**, a benchmark that unifies the comparison of Text-to-SQL and Text-to-Python (Pandas). SQL, being declarative, relies on the implicit behavior of the DBMS (null handling, optimizer decisions), whereas Python, being procedural, requires explicit step-by-step logic. Because of this difference, Python is **more sensitive to underspecified intent**. When domain-knowledge-based ambiguity resolution is applied via the **Logic Completion Framework (LCF)**, the performance of Python and SQL **converges to nearly the same level**, demonstrating that the root cause of the performance gap is not generation capability but **missing context**. It also corrects 259 logic errors in the BIRD dataset, providing a refined benchmark.

## Progression
- **next** [DPC: Training-Free Text-to-SQL Candidate Selection via Dual-Paradigm Consistency](260416_DPC_Training_Free_Text_to_SQL_Candidate_Selection.md) · 260416
- **next** [BIRD-Persona: A Persona-Aware Benchmark for SQL and pandas Analytics Code Generation](261121_Paper_BIRD_Persona_A_Persona_Aware_Benchmark_For_SQL_And_Pandas_Analytics_Code_Generation.md) · 261121 — extends BIRD-Python with novice/expert rewrites and schema variants; finds the SQL-over-pandas gap persists, where BIRD-Python found it closes once missing logic is supplied
- **see also** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
