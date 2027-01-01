# SQaLe: A Large Text-to-SQL Corpus Grounded in Real Schemas

**Source** arXiv · 2025-12-16 · [original](https://arxiv.org/abs/2602.22223) · Cornelius Wolff, Daniel Gomm (Centrum Wiskunde & Informatica; University of Amsterdam), Madelon Hulsebos (Centrum Wiskunde & Informatica) (v1, 16 Dec 2025)
**Difficulty** L2 · **Verdict** CORE

## Abstract
In Text-to-SQL model development, the scarcity of large-scale training data and the limits of schema complexity/domain diversity are the core bottlenecks. This paper proposes SQaLe, a large-scale semi-synthetic dataset that expands 135,875 schemas from SchemaPile's 22,989 real database schemas and, on that basis, builds 517,676 high-quality (question, schema, query) triples. Through a 3-stage pipeline of schema sampling, question synthesis, and SQL generation, it simultaneously guarantees realistic schema variability and execution validity. It shows an overwhelming advantage over existing benchmarks in schema scale (median 91 tables, 435 columns) and foreign-key relations (13.2 million), claiming to be the most realistic large-scale Text-to-SQL dataset to date.

## Progression
- **prev** [EHRSQL: A Practical Text-to-SQL Benchmark for Electronic Health Records](230116_EHRSQL_Practical_Text_to_SQL_Electronic_Health_Records.md) · 230116
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304 — SQaLe differentiates against OmniSQL/SynSQL-2.5M by name (real-schema realism vs synthetic-DB diversity, 8.2x schema count)
- **prev** [ReFoRCE: A Text-to-SQL Agent with Self-Refinement, Consensus Enforcement, and Column Exploration](250202_Paper_ReFoRCE_A_Text_To_SQL_Agent_With_Self_Refinement_Consensus_Enforcement_And_Column_Exploration.md) · 250202 — SQaLe reuses ReFoRCE as the SQL-construction stage of its corpus-generation pipeline (multi-candidate voting for execution validity, ~12s/query H100) - downstream adoption as data infrastructure
- **next** [RingSQL: Generating Synthetic Data with Schema-Independent Templates for Text-to-SQL Reasoning Models](260109_RingSQL_Schema_Independent_Templates.md) · 260109
- **next** [Business Logic-Driven Text-to-SQL Data Synthesis](260120_Business_Logic_Driven_Text_to_SQL_Data_Synthesis.md) · 260120
- **next** [SPENCE: A Syntactic Probe for Detecting Contamination in NL2SQL Benchmarks](260420_SPENCE_Syntactic_Probe_Contamination_NL2SQL_Benchmarks.md) · 260420
- **next** [NL2SQLBench: A Modular Benchmarking Framework for LLM-Enabled NL2SQL Solutions](260413_NL2SQLBench_Modular_Benchmarking_Framework.md) · 260413
