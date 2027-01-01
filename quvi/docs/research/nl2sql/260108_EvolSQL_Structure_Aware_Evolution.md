# EvolSQL: Structure-Aware Evolution for Scalable Text-to-SQL Data Synthesis

**Source** arXiv · 2026-01-08 · [original](https://arxiv.org/abs/2601.04875) · Xuanguang Pan, Chongyang Tao, Jiayuan Bai, Jianling Gao, Zhengwei Tao, Xiansheng Zhou, Gavin Cheung, Shuai Ma (SKLCCSE Lab, Beihang University; Peking University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Effective Text-to-SQL model training remains difficult due to the scarcity of high-quality yet structurally complex datasets. Existing methods either rely on limited human-annotated data, or simply prompt an LLM to generate synthetic data without explicit control over SQL structure, resulting in a lack of structural diversity and complexity. This paper proposes **EvolSQL**, a structure-aware data synthesis framework that uses 6 atomic transformation operators derived from the SQL Abstract Syntax Tree (AST) to progressively evolve seed SQL into greater complexity. After expanding question diversity and schema coverage with Exploratory Query-SQL expansion, it systematically increases query complexity across the relational, predicate, aggregation, and nesting dimensions via an adaptive directional evolution strategy. It guarantees high-quality data pairs through execution-grounded SQL refinement and schema-aware deduplication, achieving performance where a **7B model surpasses SynSQL (2.5M) data using only 1/18 of it**.

## Progression
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304 — EvolSQL benchmarks against OmniSQL-7B/SynSQL-2.5M by name, BIRD dev 65.1 vs 63.9 at 1/18 the data
- **next** [Business Logic-Driven Text-to-SQL Data Synthesis](260120_Business_Logic_Driven_Text_to_SQL_Data_Synthesis.md) · 260120
- **next** [RingSQL: Generating Synthetic Data with Schema-Independent Templates for Text-to-SQL Reasoning Models](260109_RingSQL_Schema_Independent_Templates.md) · 260109
- **next** [SemanticAgent: A Semantics-Aware Framework for Text-to-SQL Data Synthesis](260423_SemanticAgent_Semantics_Aware_Text_to_SQL_Data_Synthesis.md) · 260423
