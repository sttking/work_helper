# Graphix-T5: Mixing Pre-Trained Transformers with Graph-Aware Layers for Text-to-SQL Parsing

**Source** AAAI 2023 · 2023-01-18 · [original](https://arxiv.org/abs/2301.07507) · Jinyang Li, Binyuan Hui, Reynold Cheng, Bowen Qin, Chenhao Ma, Nan Huo, Fei Huang, Wenyu Du, Luo Si, Yongbin Li (The University of Hong Kong, Alibaba DAMO Academy)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/AlibabaResearch/DAMO-ConvAI/tree/main/graphix

## Abstract

This work simultaneously addresses two problems in text-to-SQL parsing: graph-based encoding ([RAT-SQL (191110)](191110_RAT_SQL_Relation_Aware_Schema_Encoding_And_Linking.md), [LGESQL (210601)](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md)) captures schema structure well but is incompatible with pre-trained language models, while a pre-trained transformer (T5) provides strong language understanding but lacks a structural inductive bias for schema structure. Graphix-T5 inserts graph-aware layers (GRAPHIX layers) into the T5 encoder, proposing a mixed architecture that learns semantic encoding and structural representation simultaneously at every layer. GRAPHIX-T5-large achieves EM +5.7% and EX +6.6% over vanilla T5-large, surpasses even the larger T5-3B, and, when combined with PICARD, ranked #1 on the Spider test leaderboard.

## Progression
- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **prev** [RASAT: Integrating Relational Structures into Pretrained Seq2Seq Model for Text-to-SQL](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) · 220514
- **prev** [RAT-SQL: Relation-Aware Schema Encoding and Linking for Text-to-SQL Parsers](191110_RAT_SQL_Relation_Aware_Schema_Encoding_And_Linking.md) · 191110
- **prev** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
