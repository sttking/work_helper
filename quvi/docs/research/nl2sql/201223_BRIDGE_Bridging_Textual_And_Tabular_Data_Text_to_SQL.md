# Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing

**Source** Findings of EMNLP 2020 · 2020-12-23 · [original](https://arxiv.org/abs/2012.12627) · Xi Victoria Lin, Richard Socher, Caiming Xiong (Salesforce Research)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Proposes BRIDGE, a sequential architecture for cross-domain text-to-SQL semantic parsing.
**Building on [GAP (201218)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md), which strengthened contextual representations via synthetic-data pre-training, BRIDGE achieves Spider dev 71.1% and WikiSQL 92.6% through DB content anchoring — augmenting the column fields directly with the cell values mentioned in the question.**
It represents the question and DB schema as a **tagged sequence** and augments each column field with the cell values mentioned in the question, joining textual and tabular data into a single sequence. After encoding with BERT, it applies a pointer-generator decoder and schema-consistency-driven search-space pruning. It achieves Spider **71.1% dev / 67.5% test** (ensemble, exact set match) and WikiSQL **92.6% dev / 91.9% test**.

_(Verification notes: the Spider figures are **exact set match**, not EM; the WikiSQL figures require **execution-guided decoding** and are not SOTA on test. The paper's actual leaderboard claim is top-1 on Spider by **execution accuracy**. Most importantly, the paper's own ablation finds the cell values themselves contribute nothing.)

## Progression

This paper is the DB content anchoring stage of the **NL-PreLLM-Table** progression — the direct prototype of the LLM-era paradigm that treats schema as prompt context. Same-line peers:
- [TAPAS (200405)](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) — origin
- [TaBERT (200520)](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) — joint text+table
- [GAP (201218)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) — synthetic question-SQL augmentation
- [TAPEX (210716)](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) — SQL execution simulation
- [Table Meets LLM (230522)](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) — the LLM-transition moment

- **prev** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405
- **prev** [TaBERT: Pretraining for Joint Understanding of Textual and Tabular Data](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) · 200517
- **prev** [ValueNet: A Natural Language-to-SQL System that Learns from Database Information](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) · 200601
- **prev** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **prev** [Learning Contextual Representations for Semantic Parsing with Generation-Augmented Pre-Training (GAP)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) · 201218
- **prev** [DuoRAT: Towards Simpler Text-to-SQL Models](201021_DuoRAT_Towards_Simpler_Text_to_SQL_Models.md) · 201021
- **next** [TAPEX: Table Pre-training via Learning a Neural SQL Executor](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) · 210716
- **next** [Table Meets LLM: Can Large Language Models Understand Structured Table Data? A Benchmark and Empirical Study](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) · 230522
- **next** [KaggleDBQA: Realistic Evaluation of Text-to-SQL Parsers](210622_KaggleDBQA_Realistic_Evaluation_Text_to_SQL.md) · 210622
