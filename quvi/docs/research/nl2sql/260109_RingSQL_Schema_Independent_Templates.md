# RingSQL: Generating Synthetic Data with Schema-Independent Templates for Text-to-SQL Reasoning Models

**Source** arXiv · 2026-01-09 · [original](https://arxiv.org/abs/2601.05451) · Marko Sterbentz, Cameron Barrie, Kristian J. Hammond (**Northwestern University**) · Kevin Cushing (**Purdue University**)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/nu-c3lab/RingSQL

## Abstract

**In the flow where ["OmniSQL/SynSQL" (250304)](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) and [«EvolSQL» (260108)](260108_EvolSQL_Structure_Aware_Evolution.md) formed the synthetic-data progression line, RingSQL attempts a compromise between template-based reliability and LLM scalability.**

The advancement of Text-to-SQL systems has been driven by larger models and improved datasets, yet the scarcity of high-quality training data still constrains progress. Manual data generation is costly, and existing synthesis methods have a **trade-off between reliability and scalability** -- template-based approaches guarantee SQL correctness but require per-schema templates, while LLM-based generation scales easily but lacks quality and correctness guarantees. This paper proposes **RingSQL**, a hybrid data-generation framework that combines **schema-independent query templates** with **LLM-based paraphrasing**. This approach preserves SQL correctness across diverse schemas while providing broad linguistic diversity. Experiments show that a model trained on RingSQL-generated data achieved an **average +2.3% accuracy improvement across 6 Text-to-SQL benchmarks** over other synthetic data. Crucially, the "templates" are **not parameterized SQL strings** but analytic plans (SQR) over a semantic labeling of the database (a **Ring**), which is what lets one template serve any schema.

## Progression
- **prev** [SQaLe: A Large Text-to-SQL Corpus Grounded in Real Schemas](251216_SQaLe_Large_Text_to_SQL_Corpus.md) · 251216
- **prev** [EvolSQL: Structure-Aware Evolution for Scalable Text-to-SQL Data Synthesis](260108_EvolSQL_Structure_Aware_Evolution.md) · 260108
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304
- **next** [Business Logic-Driven Text-to-SQL Data Synthesis](260120_Business_Logic_Driven_Text_to_SQL_Data_Synthesis.md) · 260120
- **next** [SemanticAgent: A Semantics-Aware Framework for Text-to-SQL Data Synthesis](260423_SemanticAgent_Semantics_Aware_Text_to_SQL_Data_Synthesis.md) · 260423
- **next** [TSSDA: An Autonomous Agent for Constructing a Time-Series Text-to-SQL Benchmark](261101_Paper_TSSDA_Autonomous_Agent_Constructing_Time_Series_Text_to_SQL_Benchmark.md) · 261101 — RingSQL reuses query-level structural templates; TSSDA argues sampling and synchronization differences break that reuse for time-series data and adds a temporal-aware memory
