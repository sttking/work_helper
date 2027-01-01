# SADGA: Structure-Aware Dual Graph Aggregation Network for Text-to-SQL

**Source** NeurIPS 2021 · 2021-11-01 · [original](https://arxiv.org/abs/2111.00653) · Ruichu Cai, Jinjie Yuan, Boyan Xu, Zhifeng Hao (School of Computer Science, Guangdong University of Technology; **Peng Cheng Laboratory**, Shenzhen; **Shantou University**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

In cross-domain Text-to-SQL, the core challenge is generalization to database schemas unseen during training.
**Going beyond [LGESQL(210601)](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md), which jointly encoded question and schema into a single heterogeneous graph, SADGA separately constructs a question graph and a schema graph and then learns cross-graph alignment via structure-aware aggregation, achieving Spider dev 73.1%.**
SADGA constructs the natural-language question and the database schema as a dual graph — a **question graph** and a **schema graph** respectively — and proposes a **structure-aware aggregation** method that learns the mapping between the two graphs. This aggregation comprises three mechanisms: Global Graph Linking, Local Graph Linking, and the Dual-Graph Aggregation Mechanism.

Whereas existing RAT-SQL puts question tokens and schema elements into a single heterogeneous graph and processes them with relation-aware self-attention, SADGA constructs question and schema as separate graphs and then learns cross-graph alignment via structure-aware aggregation. This approach more faithfully preserves the internal structure of each graph (the question's grammatical dependency relations, the schema's FK/PK relations) while effectively aligning the two graphs. On the Spider benchmark, when combined with the [GAP (201218)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) encoder it achieves dev 73.1% and test 70.1% exact match, ranking 3rd on the Spider leaderboard at the time of publication.

## Progression

This paper is the *dual graph cross-aggregation* stage of the **NL-PreLLM-Graph** progression — the branch from a single graph to question/schema separation. Same-line peers:
- [IRNet (190520)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) — origin
- [IGSQL (201105)](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) — context-dependent
- [LGESQL (210601)](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) — line graph edge
- [RASAT (220514)](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) — relational seq2seq integration
- [Proton (220614)](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) — closing probing

- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **prev** [IGSQL: Database Schema Interaction Graph Based Neural Model for Context-Dependent Text-to-SQL Generation](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) · 201105
- **prev** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
- **prev** [RAT-SQL: Relation-Aware Schema Encoding and Linking for Text-to-SQL Parsers](191110_RAT_SQL_Relation_Aware_Schema_Encoding_And_Linking.md) · 191110
- **prev** [Learning Contextual Representations for Semantic Parsing with Generation-Augmented Pre-Training (GAP)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) · 201218
- **next** [RASAT: Integrating Relational Structures into Pretrained Seq2Seq Model for Text-to-SQL](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) · 220514
- **next** [Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) · 220628
