# DBCopilot: Scaling Natural Language Querying to Massive Databases

**Source** EDBT 2025 · 2023-12-06 · [original](https://arxiv.org/abs/2312.03463) · Tianshu Wang, Xiaoyang Chen, Hongyu Lin, Xianpei Han, Le Sun, Hao Wang, Zhenyu Zeng
**Difficulty** L3 · **Verdict** CORE

## Abstract
Existing LLM-based NL2SQL targets a single or a few DBs and does not address the schema routing problem in large-scale DB environments. **Where [RESDSQL (230212)](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) established the decoupling of schema linking from SQL generation *within a single DB*, DBCopilot lifts that decoupling one level up — to routing across hundreds of DBs before linking begins.** DBCopilot proposes a framework that **decouples schema-agnostic NL2SQL into schema routing and SQL generation**. It uses a lightweight seq2seq model (T5-base) as a **differentiable search index** to build a semantic mapping of large-scale DB schemas and routes the NL question directly to the target DB and table. Because it generates the schema identifier directly as a token sequence without enumerating all schemas, it scales even to hundreds of tables. It also introduces **reverse schema-to-question generation** to automatically adapt to large-scale DBs without manual annotation. It greatly surpasses prior baselines with database recall@1 of 85.01% (+12.67pp) on Spider and 88.92% (+11.93pp) on Bird, and end-to-end SQL generation improves by **up to 10.83% EX**.

## Progression
- **prev** [RESDSQL: Decoupling Schema Linking and Skeleton Parsing for Text-to-SQL](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) · 230212
- **next** [RSL-SQL: Robust Schema Linking in Text-to-SQL Generation](241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md) · 241031
- **next** [Agentic NL2SQL to Reduce Computational Costs](251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md) · 251016
- **next** [AutoLink: Autonomous Schema Exploration for Scalable Schema Linking](251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md) · 251121
- **rival** [MDB-Link: Hierarchical Schema Linking for Multi-Database Text-to-SQL](260810_Paper_MDB_Link_Hierarchical_Schema_Linking_For_Multi_Database_Text_To_SQL.md) · 260810 — Index-and-rerank routing vs trained seq2seq router
