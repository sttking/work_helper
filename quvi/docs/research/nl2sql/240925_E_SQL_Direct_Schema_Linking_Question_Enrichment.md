# E-SQL: Direct Schema Linking via Question Enrichment in Text-to-SQL

**Source** arXiv · 2024-09-25 · [original](https://arxiv.org/abs/2409.16751) · Hasan Alp Caferoğlu, Özgür Ulusoy — Bilkent University, Ankara, Turkey
**Difficulty** L2 · **Verdict** CORE

## Abstract

**Whereas [Distillery (240814)](240814_Distillery_Death_of_Schema_Linking.md) argued for omitting schema linking,** this pipeline performs schema linking via a **Question Enrichment** approach that directly injects relevant DB elements (tables, columns, values) and conditions into the natural-language question. Without a separate schema-filtering step, it enriches the question itself and passes it to the LLM. It achieves 66.29% EX on BIRD benchmark complex queries. It finds that schema filtering is unnecessary for advanced commercial LLMs but still effective for small models.

## Progression
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **prev** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421 — differentiation: DIN-SQL separate schema-linking module vs E-SQL direct schema injection into the question
- **next** [RSL-SQL: Robust Schema Linking in Text-to-SQL Generation](241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md) · 241031
- **next** [Schema-R1: A Reasoning Training Approach for Schema Linking](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) · 250613 — NL-9 BIRD schema-linking metric chain: question enrichment replacing filtering vs RL-trained filter accuracy
- **next** [Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL](250121_Is_Long_Context_All_You_Need_NL2SQL.md) · 250121 — differentiation-table baseline: E-SQL is ICL-based but context-limited; this paper applies many-shot ICL via extended context
- **next** [GRIPS: An Empirical Study of Pre-SQL Grounding Information for SQL Generation](261102_Paper_GRIPS_Empirical_Study_Pre_SQL_Grounding_Information_For_SQL_Generation.md) · 261102 — E-SQL injects linked schema and candidate predicates into the question before generation; GRIPS asks which of those pre-SQL fields help and finds adding more does not consistently help
