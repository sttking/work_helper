# ValueNet: A Natural Language-to-SQL System that Learns from Database Information

**Source** ICDE 2021 · 2020-06-01 · [original](https://arxiv.org/abs/2006.00888) · Ursin Brunner, Kurt Stockinger (**ZHAW Zurich University of Applied Sciences**, Winterthur, Switzerland)
**Difficulty** L2 · **Verdict** CORE

## Abstract

We propose the first end-to-end system to explicitly address the value prediction problem of correctly inserting actual DB values into the SQL WHERE clause in Text-to-SQL.
**Shifting the axis away from [EditSQL(190900)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md)'s focus on reuse and editing of SQL structure, it introduces DB value utilization (pre-RAG retrieval) that extracts value candidates via NER and DB scanning to fill WHERE-clause values, achieving Spider EX 67%.**
Whereas prior systems (IRNet, RAT-SQL) left values as placeholders or ignored them, ValueNet extracts value candidates from the NL question via Named Entity Recognition and heuristics, and scans the DB base data to also generate value candidates not explicitly stated in the question. By introducing a value slot into the SemQL 2.0 grammar — an extension of IRNet's SemQL — it trains the encoder-decoder architecture to select the correct value. On the Spider benchmark, it achieves 67% for ValueNet_light and 62% for ValueNet under execution accuracy.

## Progression

This paper is the *DB value utilization* stage of the **NL-PreSpider-Seq** progression — one of the last major advances in single-DB-environment sequence-level SQL generation after Spider's full-scale introduction. Same-line peers:
- [Execution-Guided Decoding (180709)](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) — origin
- [SQLOVA (190204)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) — dawn of the BERT era
- [EditSQL (190900)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) — editing paradigm
- [NatSQL (210911)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) — intermediate representation simplification

- **prev** [Robust Text-to-SQL Generation with Execution-Guided Decoding](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) · 180709
- **prev** [A Comprehensive Exploration on WikiSQL with Table-Aware Word Contextualization (SQLOVA)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) · 190204
- **prev** [Editing-Based SQL Query Generation for Cross-Domain Context-Dependent Questions (EditSQL)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) · 190902
- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **next** [Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing (BRIDGE)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) · 201223
- **next** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911
- **next** [Bootstrapping Semantic Layer from Execution for Text-to-SQL](260604_Bootstrapping_Semantic_Layer_From_Execution_For_Text_To_SQL.md) · 260604
- **next** [Benchmarking Query Analysis in High Cardinality Situations](240315_Blog_Benchmarking_Query_Analysis_In_High_Cardinality_Situations.md) · 240315 — established value handling as a distinct sub-problem this benchmark re-stages
