# TAPEX: Table Pre-training via Learning a Neural SQL Executor

**Source** ICLR 2022 · 2021-07-16 · [original](https://arxiv.org/abs/2107.07653) · Qian Liu, Bei Chen, Jiaqi Guo, Morteza Ziyadi, Zeqi Lin, Weizhu Chen, Jian-Guang Lou (**Beihang University**; **Xi'an Jiaotong University**; **Microsoft Research Asia**; **Microsoft Azure AI**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes learning a neural SQL executor as a pre-training method for tabular data.
**Going beyond [BRIDGE(201223)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md), which connected tables and text via DB content anchoring, it trains a language model to imitate the execution results of synthetic SQL — a neural SQL executor pre-training that achieves SOTA of WikiSQL 89.5% and WikiTQ 57.5%.**
It automatically generates a large-scale corpus consisting of synthetic SQL queries and their execution results, and trains the language model to imitate SQL execution. Grounded in the key insight that "learning to execute SQL means learning to reason over tables," it achieves SOTA with WikiSQL 89.5%, WikiTQ 57.5%, SQA 74.5%, and TabFact 84.2%.

## Progression

This paper is the SQL-execution-simulation stage of the **NL-PreLLM-Table** progression — the peak of the pretraining era, after which the paradigm shifts to the LLM era. Same-line peers:
- [TAPAS (200405)](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) — origin
- [TaBERT (200520)](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) — joint text+table encoding
- [GAP (201218)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) — synthetic question-SQL augmentation
- [BRIDGE (201223)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) — DB content anchoring
- [Table Meets LLM (230522)](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) — the LLM transition point

- **prev** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803
- **prev** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405
- **prev** [TaBERT: Pretraining for Joint Understanding of Textual and Tabular Data](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) · 200517
- **prev** [Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing (BRIDGE)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) · 201223
- **prev** [Learning Contextual Representations for Semantic Parsing with Generation-Augmented Pre-Training (GAP)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) · 201218
- **next** [Table Meets LLM: Can Large Language Models Understand Structured Table Data? A Benchmark and Empirical Study](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) · 230522
- **next** [MultiTabQA: Generating Tabular Answers for Multi-Table Question Answering](230522_Paper_MultiTabQA_Generating_Tabular_Answers_For_Multi_Table_Question_Answering.md) · 230522 — tapex-base is MultiTabQA's backbone and baseline; single-table neural SQL executor
- **next** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — executability as a corpus quality filter, reached from opposite directions (link inherited from the merged 250529 blog entry)
