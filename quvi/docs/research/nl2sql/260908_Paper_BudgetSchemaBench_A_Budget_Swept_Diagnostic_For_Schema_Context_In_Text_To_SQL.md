# BudgetSchemaBench: A Budget-Swept Diagnostic for Schema Context in Text-to-SQL

**Source** COLM 2026 Workshop on Context Beyond the Window · 2026-09-08 · [original](https://arxiv.org/abs/2610.00092) · Chen Shen (Megagon Labs)
**Difficulty** L3 · **Verdict** CORE

## Abstract

When the schema of a large catalog cannot fit into the prompt, a data agent has to choose between covering more tables and describing each table in more detail. BudgetSchemaBench measures that choice. It pools the BIRD dev and train databases into one 80-database, 597-table catalog (127,560 cl100k tokens), and uses the 69 train databases only as distractors. It sweeps a schema-context budget K of 2.5, 10, 25 and 50% of the catalog and packs whole tables greedily in retriever-rank order. The two retrievers, one lexical and one dense (text-embedding-3-small), read only table and column names, so their ranking is identical under every serialization (raw DDL with sample rows, enriched with human column descriptions, or a hybrid). Relevance labels are parsed from gold SQL with no human or LLM annotation. A source-namespace contract counts a query that returns the right rows from the wrong database as an error.

On 1,279 held-out questions with gpt-5.4-mini, going from the smallest to the largest budget raises EX by 18 points under lexical retrieval (0.38→0.55, tracking table recall 0.60→0.90). Under dense retrieval the gain is only 3 points, because recall is already 0.92 at the smallest budget. When the gold tables are guaranteed, the three serializations differ by at most 2 points. That is a bounded null, with a widest CI of ±4 points, and the preregistered equivalence margin was not met. When the gold tables are removed, the model still answers 4–19% of questions correctly. Of those correct predictions, 94.6% name a removed table exactly. The author reads this as schema reconstructed from parametric memory, but it is not yet separated from generic naming priors. DeepSeek-V4-Flash reproduces all three patterns. All of this comes from one author and one BIRD-derived catalog.

## Progression
- **prev** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814 — single-DB recall/distractor measurement -> pooled multi-DB budget sweep
- **peer** [Finding the Right Tables and Columns: A Benchmark and Corpus-Adaptive Embeddings for SQL Schema Retrieval](260714_Paper_Finding_The_Right_Tables_And_Columns_Benchmark_Corpus_Adaptive_Embeddings_SQL_Schema_Retrieval.md) · 260714
- **see also** [Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL](250121_Is_Long_Context_All_You_Need_NL2SQL.md) · 250121 · [GRIPS: An Empirical Study of Pre-SQL Grounding Information for SQL Generation](261102_Paper_GRIPS_Empirical_Study_Pre_SQL_Grounding_Information_For_SQL_Generation.md) · 261102
