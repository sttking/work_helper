# SQL-to-Schema Enhances Schema Linking in Text-to-SQL

**Source** arXiv preprint · 2024-05-15 · [original](https://arxiv.org/abs/2405.09593) · Sun Yang (Peking Univ.), Qiong Su (Guizhou Univ.), Zhishuai Li (**SenseTime Research**), Ziyue Li (Univ. of Cologne), Hangyu Mao (**SenseTime Research**), Chenxi Liu (NTU Singapore), Rui Zhao (**SenseTime Research**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This work analyzes the various error types that arise in Text-to-SQL systems and proposes a **reverse schema linking** technique. **In the NL-9 schema-linking progression, after [RESDSQL(230212)](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) decoupled linking from generation, this work reverses the order and proposes that "SQL embeds schema linking."** Instead of the conventional "question → schema filtering → SQL generation" order, it uses a two-stage approach: **first generate an initial SQL using the full schema**, then extract the tables and columns used in that SQL to construct a **concise schema**. It achieves the best performance over existing schema linking techniques on CodeLlama-34B, and when using GPT-4 it matches mainstream Text-to-SQL methods on the Spider dataset. A second, less-cited contribution: the paper claims to be **the first to define an evaluation metric for the schema-linking module in isolation** — `table-recall@4` — so that a linking method can be validated without waiting for downstream SQL generation.

## Progression
- **prev** [RESDSQL: Decoupling Schema Linking and Skeleton Parsing for Text-to-SQL](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) · 230212 — NL-9: SQL-to-Schema inverts RESDSQL's decoupling into integration - SQL generation embeds schema linking
- **next** [IBM Text-to-SQL Generator Tops Leaderboard](240711_IBM_Granite_Text2SQL.md) · 240711 — NL-9: SQL-to-Schema inverts linking order but stays generative; ExSL replaces generation with token-level classification
- **next** [RSL-SQL: Robust Schema Linking in Text-to-SQL Generation](241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md) · 241031 — NL-9 contrast: RSL-SQL's bidirectional linking module vs SQL-to-Schema's SQL-generation-as-linking (single model)
- **rival** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814 — NL-9 opposing remedies: Distillery says omit schema linking; SQL-to-Schema says keep it but invert the order (esp. for small models)
- **peer** [EviLink: Multi-Path Schema Linking with Uncertainty-Guided Evidence Acquisition for Large-Scale Text-to-SQL](260528_EviLink_Multi_Path_Schema_Linking_Uncertainty_Guided_Evidence_Acquisition.md) · 260528
