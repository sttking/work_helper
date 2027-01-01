# Same Data, Different Schemas: Robustness of LLM-based Text-to-SQL

**Source** arXiv preprint · 2026-05-25 · [original](https://arxiv.org/abs/2605.25838) · Nitin Kanchinadam, Aditya Menachery, Amol Deshpande
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLMs consistently deliver strong performance on text-to-SQL benchmarks, but their robustness to schema variation remains poorly understood. This paper proposes a framework for evaluating text-to-SQL performance over **multiple semantically equivalent relational schemas** derived from a single shared Entity-Relationship (ER) model. Holding semantic consistency fixed while varying only the structural "shredding" choice (how the ER is decomposed into tables), it tests the same question against multiple schema variants using four leading LLMs. The results show that schema structure significantly affects LLM behavior: across conceptually equivalent schemas, models frequently generate **SQL that returns different answers**. Additionally providing the ER specification improves performance, but does not fully resolve the inconsistency. The framework can also be used to generate synthetic datasets for model training, suggesting a mechanism for strengthening robustness through systematic schema variation.

## Progression
- **peer** [EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) · 260311 · [Dr.Spider: A Diagnostic Evaluation Benchmark towards Text-to-SQL Robustness](230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md) · 230121 · [Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL](241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md) · 241217 · [SynSQL: Synthesizing Relational Databases for Robust Evaluation of Text-to-SQL Systems](260429_SynSQL_Synthesizing_Relational_Databases_Robust_Evaluation_Text_to_SQL.md) · 260429 · [The Case for Text-to-SQL Friendly Logical Database Design](260602_The_Case_For_Text_To_SQL_Friendly_Logical_Database_Design.md) · 260602
