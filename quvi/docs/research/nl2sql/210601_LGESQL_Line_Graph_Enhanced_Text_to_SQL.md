# LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations

**Source** ACL 2021 · 2021-06-02 · [original](https://arxiv.org/abs/2106.01093) · Ruisheng Cao, Lu Chen, Zhi Chen, Yanbin Zhao, Su Zhu, Kai Yu (X-LANCE Lab, Shanghai Jiao Tong University; State Key Lab of Media Convergence Production Technology and Systems; **AISpeech Co., Ltd.**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

To address the heterogeneous graph encoding problem in the Text-to-SQL task, this work proposes the line-graph-based LGESQL.
**Going beyond [IGSQL(201105)](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md), which introduced a node-centric schema interaction graph, LGESQL promotes edges to first-class citizens via a line graph, propagating messages through the topology of directed edges, and achieves Spider ELECTRA 72.0%.**
Existing methods parameterize in a node-centric way by using a different weight matrix per edge type, which ignores the rich semantics inherent in the topological structure of edges and fails to distinguish local relations from non-local relations for each node. LGESQL leverages a line graph to propagate messages not only through node-to-node connections but also through the topology of directed edges, and during graph iteration it distinguishes and integrates local and non-local relations. In addition, it designs an auxiliary graph pruning task to strengthen the encoder's discriminative ability. On the Spider benchmark, it achieves 62.8% exact match with [GloVe (141025)](../foundations/141025_GloVe_Global_Vectors_For_Word_Representation.md) and 72.0% with ELECTRA, setting the SOTA at the time.

## Progression

This paper is the *line graph (edge as node)* stage of the **NL-PreLLM-Graph** progression — the evolution following IRNet's schema linking and IGSQL's multi-turn graph. Same-line peers:
- [IRNet (190520)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) — origin: schema linking + SemQL IR
- [IGSQL (201105)](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) — context-dependent interaction graph
- [SADGA (211101)](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) — dual graph cross-aggregation
- [RASAT (220514)](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) — relational seq2seq
- [Proton (220614)](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) — closing probing analysis

- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **prev** [RAT-SQL: Relation-Aware Schema Encoding and Linking for Text-to-SQL Parsers](191110_RAT_SQL_Relation_Aware_Schema_Encoding_And_Linking.md) · 191110
- **prev** [IGSQL: Database Schema Interaction Graph Based Neural Model for Context-Dependent Text-to-SQL Generation](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) · 201105
- **prev** [GloVe: Global Vectors for Word Representation](../foundations/141025_GloVe_Global_Vectors_For_Word_Representation.md) · 141025
- **next** [SADGA: Structure-Aware Dual Graph Aggregation Network for Text-to-SQL](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) · 211101
- **next** [RASAT: Integrating Relational Structures into Pretrained Seq2Seq Model for Text-to-SQL](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) · 220514
- **next** [Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) · 220628
- **next** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911
- **next** [Graphix-T5: Mixing Pre-Trained Transformers with Graph-Aware Layers for Text-to-SQL Parsing](230107_Graphix_T5_Mixing_Pre_Trained_Transformers_Graph_Aware.md) · 230118
- **see also** [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506 · [Finding the Right Tables and Columns: A Benchmark and Corpus-Adaptive Embeddings for SQL Schema Retrieval](260714_Paper_Finding_The_Right_Tables_And_Columns_Benchmark_Corpus_Adaptive_Embeddings_SQL_Schema_Retrieval.md) · 260714
