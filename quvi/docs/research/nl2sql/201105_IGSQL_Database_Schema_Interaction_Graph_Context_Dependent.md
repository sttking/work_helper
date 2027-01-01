# IGSQL: Database Schema Interaction Graph Based Neural Model for Context-Dependent Text-to-SQL Generation

**Source** EMNLP 2020 · 2020-11-05 · [original](https://arxiv.org/abs/2011.05744) · Yitao Cai, Xiaojun Wan (Wangxuan Institute of Computer Technology / Center for Data Science / MOE Key Lab of Computational Linguistics, Peking University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

A neural model that **models the cross-turn history of the database schema as a graph** for context-dependent text-to-SQL.
**Building on [IRNet (190520)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md), which statically encoded the question-schema relationship via schema linking and the SemQL IR, it extends graph-based schema encoding with a dynamic interaction graph that tracks how schema items are referenced across turns.**
Whereas prior approaches (such as [EditSQL (190900)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md)) leveraged only the history of previous utterances, IGSQL adds a **schema interaction graph encoder that lets each schema item's representation carry information forward across turns**, propagating only between structurally adjacent items (FK/PK pairs, same-table columns; cross-turn edges restricted to graph distance ≤ 1). _(Corrected: this is not a record of which schema items previous turns referenced — the graph topology is static and usage-independent.)_ At the decoding stage, a gate mechanism is applied to modulate the relative importance across vocabularies. It achieved the then-SOTA with QM 50.7%, IM 32.5% on SParC and QM 44.1%, IM 15.8% on CoSQL.

## Progression

This paper is the *context-dependent interaction graph* stage of the **NL-PreLLM-Graph** progression — extending IRNet's single-turn schema linking to multi-turn conversation. Same-line peers:
- [IRNet (190520)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) — origin: schema linking + SemQL IR
- [LGESQL (210601)](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) — line graph edge enhancement
- [SADGA (211101)](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) — dual graph cross-aggregation
- [RASAT (220514)](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) — relational seq2seq
- [Proton (220614)](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) — closing probing analysis

- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **prev** [Editing-Based SQL Query Generation for Cross-Domain Context-Dependent Questions (EditSQL)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) · 190902
- **prev** [CoSQL: A Conversational Text-to-SQL Challenge](190911_CoSQL_Conversational_Text_to_SQL_Challenge.md) · 190911
- **next** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
- **next** [SADGA: Structure-Aware Dual Graph Aggregation Network for Text-to-SQL](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) · 211101
- **next** [RASAT: Integrating Relational Structures into Pretrained Seq2Seq Model for Text-to-SQL](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) · 220514
- **next** [Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) · 220628
- **next** [MTSQL-R1: Towards Long-Horizon Multi-Turn Text-to-SQL via Agentic Training](251012_MTSQL_R1_Multi_Turn_Text_to_SQL_Via_Agentic_Training.md) · 251012
