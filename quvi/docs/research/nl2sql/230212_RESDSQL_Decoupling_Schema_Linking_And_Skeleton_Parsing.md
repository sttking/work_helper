# RESDSQL: Decoupling Schema Linking and Skeleton Parsing for Text-to-SQL

**Source** AAAI 2023 · 2023-02-12 · [original](https://arxiv.org/abs/2302.05965) · Haoyang Li, Jing Zhang, Cuiping Li, Hong Chen (Renmin University of China)
**Difficulty** L2 · **Verdict** CORE

## Abstract

A seq2seq framework that **decouples** schema linking and skeleton parsing. A cross-encoder ranks schema elements by relevance and injects them into the encoder, while the decoder first generates the SQL skeleton and then completes the full SQL. With T5-3B + [NatSQL (210911)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) it achieves **79.9%** EX on Spider test, and the paper became the prototype for subsequent decomposition-based research (DTS-SQL, Blar-SQL, etc.).

## Progression
- **prev** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911
- **next** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421
- **next** [DBCopilot: Scaling Natural Language Querying to Massive Databases](231206_DBCopilot_Scaling_Natural_Language_Querying_Massive_Databases.md) · 231206
- **next** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814
- **next** [SQL-to-Schema Enhances Schema Linking in Text-to-SQL](240515_SQL_to_Schema_Enhances_Schema_Linking_Text_to_SQL.md) · 240515 — NL-9: SQL-to-Schema inverts RESDSQL's decoupling into integration - SQL generation embeds schema linking
- **next** [LEAF-SQL: Level-wise Exploration with Adaptive Fine-graining for Text-to-SQL Skeleton Prediction](260510_LEAF_SQL_Level_Wise_Exploration_Adaptive_Fine_Graining_Skeleton_Prediction.md) · 260510
- **next** [Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL](241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md) · 241217 — named in differentiation table: fixed training data vs LLM-augmented adversarial data
- **next** [IBM Text-to-SQL Generator Tops Leaderboard](240711_IBM_Granite_Text2SQL.md) · 240711 — NL-9: RESDSQL separates schema linking as a stage; ExSL changes its mechanism to extractive classification
