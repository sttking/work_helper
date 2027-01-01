# Schema-Free Text-to-SQL: Learning Enterprise Database Structure from Query Logs

**Source** arXiv preprint · 2026-10-24 · [original](https://arxiv.org/abs/2610.33946) · Ömer Faruk Akgül, Nikhil Kapahi, Prajit Reddy Muppidi
**Difficulty** L2 · **Verdict** KEEP

## Abstract

Text-to-SQL systems do well on academic benchmarks but drop sharply in enterprise deployments, because they assume complete schema documentation while enterprise databases typically have cryptic naming and implicit relationships. The paper presents a text-to-SQL framework that works without schema documentation and learns database structure from historical query logs instead, which encode which tables are queried together, how they join, and which columns map to business concepts. It builds a knowledge graph from parsed query patterns and adds entity-driven GraphRAG retrieval that grounds the question in domain terminology rather than relying only on embedding similarity. Validated on an industrial deployment with expert evaluation and on the Beaver benchmark, it beats similarity-based retrieval, the dominant industry approach: on Beaver, 95.7% execution validity against 60.8% for embedding-based retrieval, and expert data engineers preferred it 70% to 10% on the internal deployment.

## Progression
- **prev** [Mining Query History to Build Better Semantic Models for AI](260423_blog_snowflake_mining_query_history_semantic_models_ai.md) · 260423 — Snowflake's blog mines query history into semantic models; this paper builds a knowledge graph from parsed query-log patterns (co-queried tables, joins, column-to-concept mapping) with entity-driven GraphRAG retrieval, evaluated on Beaver and an industrial deployment
- **next** [From Enterprise Pipelines to Agent Context: Distilling Compact Models for Schema Lineage](261201_Paper_From_Enterprise_Pipelines_To_Agent_Context_Distilling_Compact_Models_For_Schema_Lineage.md) · 261201 — NL-AutoContext mining substrates: query logs, then pipeline code
- **see also** [BEAVER: An Enterprise Benchmark for Text-to-SQL](240903_Paper_BEAVER_Enterprise_Benchmark_Text_To_SQL.md) · 240903 · [From ICL to SFT: Rethinking Workload-Adapted Enterprise NL-to-SQL with Fine-Tuned SLMs](../model_training/261212_Paper_From_ICL_To_SFT_Rethinking_Workload_Adapted_Enterprise_NL_To_SQL_With_Fine_Tuned_SLMs.md) · 261212
