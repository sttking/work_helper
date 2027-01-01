# Dial: A Knowledge-Grounded Dialect-Specific NL2SQL System

**Source** arXiv · 2026-03-08 · [original](https://arxiv.org/abs/2603.07449) · Xiang Zhang, Hongming Xu, Le Zhou, Wei Zhou, Xuanhe Zhou, Guoliang Li, Yuyu Luo, Changdong Liu, Guorun Chen, Jiang Liao, Fan Wu
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/weAIDB/Dial

## Abstract

Enterprise environments operate heterogeneous DB systems (PostgreSQL, MySQL, Oracle, etc.) simultaneously, and each DB has its own **SQL dialect**. Most existing NL2SQL methods assume the single SQLite dialect and fail to generate queries that are executable on other DB engines. Prompt-based approaches couple intent inference with dialect syntax; rule-based converters degrade native operators into generic constructs; and multi-dialect fine-tuning suffers from cross-dialect interference. Dial introduces (1) **Dialect-Aware Logical Query Planning** — converting natural language into a dialect-aware logical query plan via operator-level decomposition and divergence-aware specification, (2) **HINT-KB** — a three-tier hierarchical knowledge base consisting of a canonical syntax reference, a declarative function repository, and a procedural constraint repository, and (3) an **execution-driven debugging + semantic verification loop** — separating syntactic recovery from logic auditing to prevent semantic drift. It builds the DS-NL2SQL benchmark of 2,218 dialect-specific test cases across 6 major DB systems, achieving a 10.25% improvement in translation accuracy and a 15.77% improvement in dialect feature coverage over SOTA.

## Progression
- **next** [IndicDB -- Benchmarking Multilingual Text-to-SQL Capabilities in Indian Languages](260415_IndicDB_Benchmarking_Multilingual_Text_to_SQL_Indian_Languages.md) · 260415
- **next** [PolySQL: Scaling Text-to-SQL Evaluation Across SQL Dialects via Automated Backend Isomorphism](260508_Paper_PolySQL_Scaling_Text_to_SQL_Evaluation_Across_SQL_Dialects.md) · 260508
- **next** [Self-Refining Prompt Induction for Streaming Text-to-SQL](261031_Paper_Self_Refining_Prompt_Induction_For_Streaming_Text_to_SQL.md) · 261031 — Dial pairs dialect-aware planning with a hint knowledge base and execution repair; SRPI keeps direct generation and moves the dialect knowledge into an induced prompt
- **peer** [UniQL: Towards Dialect-Universal Benchmarking for Text-to-SQL](260606_Paper_UniQL_Towards_Dialect_Universal_Benchmarking_For_Text_To_SQL.md) · 260606
