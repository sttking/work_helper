# Editing-Based SQL Query Generation for Cross-Domain Context-Dependent Questions

**Source** EMNLP-IJCNLP 2019 · 2019-09-02 · [original](https://arxiv.org/abs/1909.00786) · Rui Zhang, Tao Yu, Heyang Er, Sungrok Shim, Eric Xue, Xi Victoria Lin, Tianze Shi, Caiming Xiong, Richard Socher, Dragomir Radev (Yale, Cornell, Salesforce Research)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Proposes an approach for cross-domain context-dependent text-to-SQL that **generates the current turn's SQL by editing the previous turn's SQL**.
**Building on [SQLOVA (190204)](190204_SQLOVA_Table_Aware_Word_Contextualization.md), which pushed single-turn accuracy to human level via BERT's table-aware contextualization, it opens the dawn of multi-turn generation with an editing paradigm that reuses and modifies the overlap of adjacent-turn SQL at the token level.**
Based on the observation that adjacent natural-language questions are linguistically dependent and their corresponding SQL queries tend to overlap, it introduces an editing mechanism that reuses and modifies the previous predicted query at the token level instead of generating each turn's SQL from scratch. To handle complex table structures, it combines an utterance-table encoder with a table-aware decoder, achieving improvements of ~25pp on question match and ~21pp on interaction match over the prior baseline (CD-Seq2Seq) on the SParC dataset.

## Progression

This paper is the *editing paradigm* stage of the **NL-PreSpider-Seq** progression — editing rather than regenerating SQL in multi-turn. Same-line peers:
- [Execution-Guided Decoding (180709)](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) — origin
- [SQLOVA (190204)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) — opening of the BERT era
- [ValueNet (200601)](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) — using DB values
- [NatSQL (210911)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) — simplifying the intermediate representation

- **prev** [Robust Text-to-SQL Generation with Execution-Guided Decoding](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) · 180709
- **prev** [A Comprehensive Exploration on WikiSQL with Table-Aware Word Contextualization (SQLOVA)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) · 190204
- **prev** [Long Short-Term Memory](../foundations/971115_Long_Short_Term_Memory.md) · 971115
- **next** [CoSQL: A Conversational Text-to-SQL Challenge](190911_CoSQL_Conversational_Text_to_SQL_Challenge.md) · 190911
- **next** [ValueNet: A Natural Language-to-SQL System that Learns from Database Information](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) · 200601
- **next** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911
- **next** [IGSQL: Database Schema Interaction Graph Based Neural Model for Context-Dependent Text-to-SQL Generation](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) · 201105
- **next** [MTSQL-R1: Towards Long-Horizon Multi-Turn Text-to-SQL via Agentic Training](251012_MTSQL_R1_Multi_Turn_Text_to_SQL_Via_Agentic_Training.md) · 251012
