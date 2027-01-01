# Business Logic-Driven Text-to-SQL Data Synthesis for Business Intelligence

**Source** arXiv · 2026-01-20 · [original](https://arxiv.org/abs/2601.14518) · Jinhui Liu¹, Ximeng Zhang², Yanbo Ai², Zhou Yu¹ — ¹**Columbia University** (Dept. of Computer Science), ²**Mercury**
**Difficulty** L2 · **Verdict** CORE

## Abstract

It is hard to obtain realistic data for evaluating Text-to-SQL agents in private BI environments. Existing synthetic-data generation methods fail to capture **business realism** — whether the questions reflect real business logic and workflows. This paper proposes a Business Logic-Driven Data Synthesis framework that generates data grounded in **business personas, work scenarios, and workflows**. It additionally secures diversity in the analytical-reasoning steps via a **business-reasoning-complexity control strategy**. Experiments on a Salesforce production DB (710 tables) achieve **98.44%** business realism for the synthetic data — **+19.5%** over OmniSQL and **+54.7%** over SQL-Factory — while maintaining **98.59%** question-SQL alignment. Even SOTA models reach only **42.86%** execution accuracy on the most complex business queries, revealing a substantial performance gap.

## Progression
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304
- **prev** [SQaLe: A Large Text-to-SQL Corpus Grounded in Real Schemas](251216_SQaLe_Large_Text_to_SQL_Corpus.md) · 251216
- **prev** [EvolSQL: Structure-Aware Evolution for Scalable Text-to-SQL Data Synthesis](260108_EvolSQL_Structure_Aware_Evolution.md) · 260108
- **prev** [RingSQL: Generating Synthetic Data with Schema-Independent Templates for Text-to-SQL Reasoning Models](260109_RingSQL_Schema_Independent_Templates.md) · 260109
