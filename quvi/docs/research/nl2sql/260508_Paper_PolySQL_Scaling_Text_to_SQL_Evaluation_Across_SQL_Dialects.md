# PolySQL: Scaling Text-to-SQL Evaluation Across SQL Dialects via Automated Backend Isomorphism

**Source** arXiv preprint · 2026-05-08 · [original](https://arxiv.org/abs/2605.07796) · Yotam Perlitz¹, Elad Venezian¹, Corentin Royer¹˒², Francesco Fusco¹, Andrea Giovannini¹ — **¹ IBM Research AI, ² ETH Zürich**
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/IBM/polysql (framework, 15 environments, live leaderboard)
> ⚠️ **Vendor provenance**: this is an IBM Research paper releasing an IBM-branded framework and leaderboard. No self-serving bias is detectable in the results — IBM's own **Granite 3.3 8B ranks last of 16 models** (21.1 avg) and Anthropic's Claude 3.5 Sonnet is the declared winner.

## Abstract

SQL dialects differ in syntax·type·function across engines, yet Text-to-SQL benchmarks mostly support only SQLite. Citing weak per-query agreement across dialects (**Cohen's κ = 0.39**), this paper shows that SQLite performance is not a reliable proxy for other dialects. PolySQL bridges the cross-dialect evaluation gap with a **dual-execution approach** that compares normalized execution results without transpiling the query. Together with three datasets, it enables large-scale cross-dialect study, revealing an average **10.1% accuracy drop** when moving from SQLite to other dialects, with **61% of the degradation being logical errors vs only 8% syntactic** — and identifying a statistically significant dialect difficulty hierarchy.

## Progression
- **prev** [The Dawn of Natural Language to SQL: Are We Fully Ready? (NL2SQL360)](240603_NL2SQL360_Dawn_Natural_Language_to_SQL.md) · 240603
- **prev** [Dial: A Knowledge-Grounded Dialect-Specific NL2SQL System](260308_Dial_Knowledge_Grounded_Dialect_Specific_NL2SQL.md) · 260308
- **prev** [SQLyzr: A Comprehensive Benchmark and Evaluation Platform for Text-to-SQL](260423_SQLyzr_Comprehensive_Benchmark_Evaluation_Platform_Text_to_SQL.md) · 260423
- **prev** [Agent-Agnostic Evaluation of SQL Accuracy in Production Text-to-SQL Systems](260430_STEF_Agent_Agnostic_Evaluation_SQL_Accuracy_Production_Text_to_SQL.md) · 260430
- **peer** [UniQL: Towards Dialect-Universal Benchmarking for Text-to-SQL](260606_Paper_UniQL_Towards_Dialect_Universal_Benchmarking_For_Text_To_SQL.md) · 260606 · [SQL-RewriteBench: A Correctness-Gated, Full-Denominator Benchmark for Statement-Level SQL Rewriting [Experiment,Analysis & Benchmark]](../dba_agent/260710_Paper_SQL_RewriteBench_Correctness_Gated_Full_Denominator_Benchmark_Statement_Level_SQL_Rewriting.md) · 260710
