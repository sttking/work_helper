# Natural SQL: Making SQL Easier to Infer from Natural Language Specifications

**Source** Findings of EMNLP 2021 · 2021-09-11 · [original](https://arxiv.org/abs/2109.05153) · Yujian Gan, Xinyun Chen, Jinxia Xie, Matthew Purver, John R. Woodward, John Drake, Qiaofu Zhang (Queen Mary University of London, UC Berkeley)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper proposes NatSQL, an intermediate representation designed to make SQL easier to generate from natural language.
**Continuing the line where [ValueNet(200601)](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) extended IRNet's SemQL into SemQL 2.0 by adding value slots — but in the opposite direction — NatSQL simplifies the IR by removing compound operators and nested subqueries, bringing the IRNet/SemQL lineage to a close.**
It removes compound operators such as GROUP BY, HAVING, and JOIN ON, removes nested subqueries, and reduces schema-linking requirements, thereby cutting SQL's expressive complexity down closer to natural language. On the Spider benchmark, applying NatSQL to several existing SOTA models yields consistent performance gains and enables valid SQL generation even from non-executable models.

## Progression

This paper is the *intermediate-representation simplification* stage of the **NL-PreSpider-Seq** progression — the final development of the IRNet/SemQL lineage. Together with the contemporaneous graph encoding line (NL-PreLLM-Graph), it closes out the pre-LLM era. Same-line peers:
- [Execution-Guided Decoding (180709)](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) — origin
- [SQLOVA (190204)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) — opening the BERT era
- [EditSQL (190900)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) — editing paradigm
- [ValueNet (200601)](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) — leveraging DB values

- **prev** [Robust Text-to-SQL Generation with Execution-Guided Decoding](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) · 180709
- **prev** [A Comprehensive Exploration on WikiSQL with Table-Aware Word Contextualization (SQLOVA)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) · 190204
- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **prev** [Editing-Based SQL Query Generation for Cross-Domain Context-Dependent Questions (EditSQL)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) · 190902
- **prev** [ValueNet: A Natural Language-to-SQL System that Learns from Database Information](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) · 200601
- **prev** [PICARD: Parsing Incrementally for Constrained Auto-Regressive Decoding from Language Models](210910_PICARD_Constrained_Auto_Regressive_Decoding.md) · 210910
- **prev** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
- **next** [RESDSQL: Decoupling Schema Linking and Skeleton Parsing for Text-to-SQL](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) · 230212
- **next** [The Nuts and Bolts of Natural Language to SQL Translation: A Systematic Analysis of Model Pipeline Optimisation Approaches and their Interactions](260712_Paper_Nuts_And_Bolts_Of_NL2SQL_Systematic_Analysis_Pipeline_Optimisation_Interactions.md) · 260712 — IR studied as extension; measures its marginal Shapley value vs isolated gain
- **next** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421 — DIN-SQL builds on NatSQL's simplified intermediate representation
