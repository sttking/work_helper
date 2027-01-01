# Memory Architectures for Multi-Turn Text-to-SQL: A Benchmark and Empirical Study

**Source** arXiv preprint · 2026-05-25 · [original](https://arxiv.org/abs/2605.26394) · Ravi Kumar Tummalapenta, Suman Addanki (**LLM Suite Engineering Team, JP Morgan Chase & Co.**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Multi-turn Text-to-SQL is central to enterprise analytics, yet most evaluation has been confined to single-turn settings. This paper proposes **EnterpriseMem-Bench**, a multi-turn Text-to-SQL benchmark of 300 sessions and 1,400 turns programmatically constructed across three enterprise domains (BIRD financial, SEC EDGAR, Northwind). It carries deterministic ground truth and per-turn memory-critical annotation, and evaluates five frontier models (GPT-5 mini, GPT-5.2, Claude Sonnet 4.5/4.6, Opus 4.6) under five memory conditions, performing a three-way ablation that isolates working-memory window size, episodic retrieval, and semantic augmentation as independent variables. It introduces the **Memory Benefit Score (MBS)** as a per-turn diagnostic metric. Key findings: stateless multi-turn collapses to zero execution accuracy by Turn 3 for every model; memory complexity does not monotonically improve accuracy (+14 to -16pp); and a generational regression in which Sonnet 4.6 falls 17-33pp behind Sonnet 4.5 on SEC EDGAR persists even under reasoning.

## Progression
- **prev** [SParC: Cross-Domain Semantic Parsing in Context](190605_SParC_Cross_Domain_Semantic_Parsing_in_Context.md) · 190605 — Predecessor multi-turn text-to-SQL benchmark
- **peer** [MTSQL-R1: Towards Long-Horizon Multi-Turn Text-to-SQL via Agentic Training](251012_MTSQL_R1_Multi_Turn_Text_to_SQL_Via_Agentic_Training.md) · 251012 · [Learning to Retrieve: Dual-Level Long-Term Memory for Text-to-SQL Agents](260530_Learning_To_Retrieve_Dual_Level_Long_Term_Memory_For_Text_To_SQL_Agents.md) · 260530
