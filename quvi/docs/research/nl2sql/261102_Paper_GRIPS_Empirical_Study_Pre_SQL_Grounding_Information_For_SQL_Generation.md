# GRIPS: An Empirical Study of Pre-SQL Grounding Information for SQL Generation

**Source** arXiv preprint · 2026-11-02 · [original](https://arxiv.org/abs/2611.02314) · Ekata Mitra, Yufei Tao, Kamalamalini Nagasundaram, Ameeta Agrawal (**Portland State University**)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Text-to-SQL can fail before any SQL is written, when a question mention is linked to the wrong table, column, value or relation, so even valid SQL returns a wrong answer. The paper asks what pre-SQL information helps a SQL generator and when more information stops helping. On TempTabQA-C and BIRD, grounding errors are the largest category among the audited failures of the plain generator (SQL Static) on both benchmarks. GRIPS (Grounding Representation and Input Processing for SQL generation) is a three-stage method that derives structured pre-SQL information so these linking decisions are explicit before query generation. With GPT-5-nano and Llama-70B, GRIPS-Adaptive beats SQL Static in 18 of 20 settings, with an average accuracy gain of 11.8 percentage points and 47.8% fewer model-call tokens. The controlled analysis shows which grounding information improves generation and that adding more pre-SQL information does not consistently help; separating question-input grounding from generation also makes failures easier to diagnose.

## Progression
- **prev** [E-SQL: Direct Schema Linking via Question Enrichment in Text-to-SQL](240925_E_SQL_Direct_Schema_Linking_Question_Enrichment.md) · 240925 — E-SQL injects linked schema and candidate predicates into the question before generation; GRIPS asks which of those pre-SQL fields help and finds adding more does not consistently help
- **see also** [BudgetSchemaBench: A Budget-Swept Diagnostic for Schema Context in Text-to-SQL](260908_Paper_BudgetSchemaBench_A_Budget_Swept_Diagnostic_For_Schema_Context_In_Text_To_SQL.md) · 260908 · [Disentangling Structure and Semantics: How Schema Representation Affects LLM-Based SQL Generation](260617_Paper_Disentangling_Structure_And_Semantics_Schema_Representation_LLM_SQL_Generation.md) · 260617
