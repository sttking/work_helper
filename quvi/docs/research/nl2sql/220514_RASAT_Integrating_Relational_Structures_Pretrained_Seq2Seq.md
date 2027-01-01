# RASAT: Integrating Relational Structures into Pretrained Seq2Seq Model for Text-to-SQL

**Source** EMNLP 2022 · 2022-05-14 · [original](https://arxiv.org/abs/2205.06983) · Jiexing Qi, Jingyao Tang, Ziwei He, Xiangpeng Wan, Yu Cheng, Chenghu Zhou, Xinbing Wang, Quanshi Zhang, Zhouhan Lin (Shanghai Jiao Tong University; **NetMind.AI / ProtagoLabs**; Microsoft Research; **IGSNRR, Chinese Academy of Sciences**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Solves the problem that relational structure greatly improves text-to-SQL but requires a dedicated architecture, making it incompatible with large pre-trained models.
**Going beyond the limitation of dedicated graph-encoder families such as [SADGA (211101)](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md), which were incompatible with large pre-trained models, it integrates relation-aware self-attention into the T5 seq2seq, keeping both relational structure and pre-training knowledge alive to achieve a Spider 75.5% SOTA.**
RASAT integrates relation-aware self-attention into the T5 seq2seq architecture, leveraging relational information while preserving T5's pre-training knowledge. It introduces a co-reference relation for multi-turn, achieving SOTA with Spider **75.5%**, SParC **52.6%**, and CoSQL **37.4%** — _all three are **execution** accuracies attained **with PICARD** on top (test EX / test IEX), not RASAT's standalone exact match._

## Progression

This paper is the *PLM integration* stage of the **NL-PreLLM-Graph** progression — integrating graph-encoding patterns into the transformer pretraining setting. Same-line peers:
- [IRNet (190520)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) — origin
- [IGSQL (201105)](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) — context-dependent
- [LGESQL (210601)](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) — line graph edge
- [SADGA (211101)](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) — dual graph cross-aggregation
- [Proton (220614)](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) — closing probing analysis

Afterward, [Graphix-T5 (230107)](230107_Graphix_T5_Mixing_Pre_Trained_Transformers_Graph_Aware.md) bridges to the LLM era.

- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **prev** [RAT-SQL: Relation-Aware Schema Encoding and Linking for Text-to-SQL Parsers](191110_RAT_SQL_Relation_Aware_Schema_Encoding_And_Linking.md) · 191110
- **prev** [IGSQL: Database Schema Interaction Graph Based Neural Model for Context-Dependent Text-to-SQL Generation](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) · 201105
- **prev** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
- **prev** [SADGA: Structure-Aware Dual Graph Aggregation Network for Text-to-SQL](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) · 211101
- **next** [Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) · 220628
- **next** [Graphix-T5: Mixing Pre-Trained Transformers with Graph-Aware Layers for Text-to-SQL Parsing](230107_Graphix_T5_Mixing_Pre_Trained_Transformers_Graph_Aware.md) · 230118
- **see also** [The Nuts and Bolts of Natural Language to SQL Translation: A Systematic Analysis of Model Pipeline Optimisation Approaches and their Interactions](260712_Paper_Nuts_And_Bolts_Of_NL2SQL_Systematic_Analysis_Pipeline_Optimisation_Interactions.md) · 260712 · [Finding the Right Tables and Columns: A Benchmark and Corpus-Adaptive Embeddings for SQL Schema Retrieval](260714_Paper_Finding_The_Right_Tables_And_Columns_Benchmark_Corpus_Adaptive_Embeddings_SQL_Schema_Retrieval.md) · 260714
