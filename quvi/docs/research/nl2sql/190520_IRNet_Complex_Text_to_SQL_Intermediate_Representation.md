# Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation

**Source** ACL 2019 · 2019-05-20 · [original](https://arxiv.org/abs/1905.08205) · Jiaqi Guo, Zecheng Zhan, Yan Gao, Yan Xiao, Jian-Guang Lou, Ting Liu, Dongmei Zhang (Xi'an Jiaotong University, Microsoft Research Asia)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes IRNet, an intermediate representation (IR) based approach for cross-domain complex text-to-SQL. To bridge the gap between natural language intent and SQL implementation details, it designs an intermediate representation called SemQL and organizes the system into a 3-stage pipeline (schema linking → SemQL synthesis → SQL inference). On the Spider benchmark it achieves 46.7% accuracy, a 19.5%p absolute improvement over the SOTA at the time.

## Progression

This paper is the origin of the **NL-PreLLM-Graph (Pre-LLM Graph/Relational Schema Encoding)** progression — the starting point of the schema linking + intermediate representation approach. Same-line peer follow-ons:
- [IGSQL (201105)](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) — context-dependent interaction graph extension
- [LGESQL (210601)](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) — edge as first-class citizen
- [SADGA (211101)](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) — dual graph (question + schema) cross-aggregation
- [RASAT (220514)](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) — integrates relational structure into pre-trained seq2seq
- [Proton (220614)](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) — closing analytical piece (probing proof that PLMs learn schema linking implicitly)

Later, [Graphix-T5 (230107)](230107_Graphix_T5_Mixing_Pre_Trained_Transformers_Graph_Aware.md) bridges into the LLM era and becomes the origin of the NL-9 progression.

- **next** [IGSQL: Database Schema Interaction Graph Based Neural Model for Context-Dependent Text-to-SQL Generation](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) · 201105
- **next** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
- **next** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911
- **next** [SADGA: Structure-Aware Dual Graph Aggregation Network for Text-to-SQL](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) · 211101
- **next** [RASAT: Integrating Relational Structures into Pretrained Seq2Seq Model for Text-to-SQL](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) · 220514
- **next** [Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) · 220628
- **next** [Graphix-T5: Mixing Pre-Trained Transformers with Graph-Aware Layers for Text-to-SQL Parsing](230107_Graphix_T5_Mixing_Pre_Trained_Transformers_Graph_Aware.md) · 230118
- **next** [RAT-SQL: Relation-Aware Schema Encoding and Linking for Text-to-SQL Parsers](191110_RAT_SQL_Relation_Aware_Schema_Encoding_And_Linking.md) · 191110
- **next** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405
- **next** [ValueNet: A Natural Language-to-SQL System that Learns from Database Information](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) · 200601
- **next** [Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing (BRIDGE)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) · 201223
- **next** [DuoRAT: Towards Simpler Text-to-SQL Models](201021_DuoRAT_Towards_Simpler_Text_to_SQL_Models.md) · 201021
- **next** [SmBoP: Semi-autoregressive Bottom-up Semantic Parsing](201023_SmBoP_Semi_Autoregressive_Bottom_Up_Semantic_Parsing.md) · 201023
- **next** [PICARD: Parsing Incrementally for Constrained Auto-Regressive Decoding from Language Models](210910_PICARD_Constrained_Auto_Regressive_Decoding.md) · 210910
