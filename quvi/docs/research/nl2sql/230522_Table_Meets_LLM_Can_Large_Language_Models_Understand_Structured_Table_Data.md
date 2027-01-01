# Table Meets LLM: Can Large Language Models Understand Structured Table Data? A Benchmark and Empirical Study

**Source** WSDM 2024 · 2023-05-22 · [original](https://arxiv.org/abs/2305.13062) · Yuan Sui, Mengyu Zhou, Mingjie Zhou, Shi Han, Dongmei Zhang (Microsoft Research Asia)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This work systematically investigates whether LLMs can truly understand **structured table data**.
**It marks the LLM-transition point for the lineage in which [TAPEX(210716)](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) taught table reasoning through dedicated table-aware pre-training, probing GPT-3.5/4's table-understanding ability in-context across 7 tasks without any pre-training.**
It builds a benchmark composed of 7 evaluation tasks and tests the performance of GPT-3.5 and GPT-4 across various input formats. It introduces a **Self-augmentation** structural prompting technique, achieving consistent performance gains across multiple datasets — TabFact (+2.31%), HybridQA (+2.13%), SQA (+2.72%), Feverous (+0.84%), ToTTo (+5.68%).

## Progression

This paper is the final stage of the **NL-PreLLM-Table** progression line — a closing piece that empirically confirms that the era of domain-specific table pretraining (TAPAS/TaBERT/GAP/BRIDGE/TAPEX) is superseded by the LLM's *in-context table understanding*. Same-line peers (chronological):
- [TAPAS (200405)](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) — origin
- [TaBERT (200520)](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md)
- [GAP (201218)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md)
- [BRIDGE (201223)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md)
- [TAPEX (210716)](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md)

- **prev** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405
- **prev** [TaBERT: Pretraining for Joint Understanding of Textual and Tabular Data](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) · 200517
- **prev** [Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing (BRIDGE)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) · 201223
- **prev** [Learning Contextual Representations for Semantic Parsing with Generation-Augmented Pre-Training (GAP)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) · 201218
- **prev** [TAPEX: Table Pre-training via Learning a Neural SQL Executor](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) · 210716
- **prev** [StructGPT: A General Framework for Large Language Model to Reason over Structured Data](230509_StructGPT_General_Framework_LLM_Reason_Structured_Data.md) · 230516
- **prev** [TabFact: A Large-scale Dataset for Table-based Fact Verification](190905_Paper_TabFact_A_Large_Scale_Dataset_For_Table_Based_Fact_Verification.md) · 190905 — earliest table-serialization sensitivity measurement (~15pp); Table Meets LLM restates it for LLMs
- **next** [MMQA: Evaluating LLMs with Multi-Table Multi-Hop Complex Questions](250424_Paper_MMQA_Evaluating_LLMs_With_Multi_Table_Multi_Hop_Complex_Questions.md) · 250424
- **next** [Table Serialization Determines Which Relations Language Models Preserve](../context_memory/261017_Paper_Table_Serialization_Determines_Which_Relations_Language_Models_Preserve.md) · 261017 — benchmarks LLM table understanding across input formats; this isolates one lookup and explains the format effect as relational locality rather than format quality
- **peer** [Large Language Models are Versatile Decomposers: Decompose Evidence and Questions for Table-based Reasoning](230131_Paper_Large_Language_Models_Are_Versatile_Decomposers_Decompose_Evidence_And_Questions_For_Table_Based_Reasoning.md) · 230131 · [H-STAR: LLM-driven Hybrid SQL-Text Adaptive Reasoning on Tables](240629_Paper_H_STAR_LLM_Driven_Hybrid_SQL_Text_Adaptive_Reasoning_On_Tables.md) · 240629 · [Weaver: Interweaving SQL and LLM for Table Reasoning](250525_Paper_Weaver_Interweaving_SQL_And_LLM_For_Table_Reasoning.md) · 250525 · [JT-DA: Enhancing Data Analysis with Tool-Integrated Table Reasoning Large Language Models](251207_Paper_JT_DA_Enhancing_Data_Analysis_With_Tool_Integrated_Table_Reasoning_Large_Language_Models.md) · 251207
