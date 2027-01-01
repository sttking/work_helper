# RAT-SQL: Relation-Aware Schema Encoding and Linking for Text-to-SQL Parsers

**Source** ACL 2020 · 2019-11-10 · [original](https://arxiv.org/abs/1911.04942) · Bailin Wang* (**University of Edinburgh**), Richard Shin* (**UC Berkeley**), Xiaodong Liu, Oleksandr Polozov, Matthew Richardson (Microsoft Research, Redmond) — * equal contribution, both interns
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/Microsoft/rat-sql

## Abstract

This paper proposes a relation-aware self-attention framework that unifies DB schema encoding and question-schema alignment in Text-to-SQL. It diagnoses the root cause of existing models' failure to generalize to unseen schemas as the absence of schema relation encoding, and resolves it by injecting pre-defined relation types between question tokens, tables, and columns into attention. On the Spider benchmark it reaches **57.2% test exact match without BERT** — "surpassing its best counterparts by **8.7% absolute**" — and **65.6% with BERT**, the new state of the art on the leaderboard. Note the paper's precise claim about the non-BERT result: it "outperforms all other methods that are **not** augmented with BERT by a large margin", and §5.2 adds that "surprisingly, it even beats other BERT-augmented models" — which holds against most, though not all, of the BERT rows in Table 2.

## Progression
- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **next** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
- **next** [RASAT: Integrating Relational Structures into Pretrained Seq2Seq Model for Text-to-SQL](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) · 220514
- **next** [SADGA: Structure-Aware Dual Graph Aggregation Network for Text-to-SQL](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) · 211101
- **next** [Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) · 220628
- **next** [Graphix-T5: Mixing Pre-Trained Transformers with Graph-Aware Layers for Text-to-SQL Parsing](230107_Graphix_T5_Mixing_Pre_Trained_Transformers_Graph_Aware.md) · 230118
