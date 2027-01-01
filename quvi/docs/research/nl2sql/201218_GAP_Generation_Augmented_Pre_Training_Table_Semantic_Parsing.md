# Learning Contextual Representations for Semantic Parsing with Generation-Augmented Pre-Training

**Source** AAAI 2021 · 2020-12-18 · [original](https://arxiv.org/abs/2012.10309) · Peng Shi, Patrick Ng, Zhiguo Wang, Henghui Zhu, Alexander Hanbo Li, Jun Wang, Cicero Nogueira dos Santos, Bing Xiang (AWS AI Labs)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This work identifies three core problems that arise when applying general-purpose language models (BERT, RoBERTa) to text-to-SQL semantic parsers, and proposes the Generation-Augmented Pre-training (GAP) framework to address them.
**Going beyond [TaBERT (200520)](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md), which performed joint pre-training on real web tables, GAP pre-trains on data in which SQL-to-Text and Table-to-Text utterances are synthesized via BART-based generation, achieving Spider EM 71.8%.**
Existing models exhibit limitations in (1) detecting column mentions within an utterance, (2) inferring columns from cell values, and (3) composing complex SQL. GAP synthesizes SQL-to-Text and Table-to-Text utterances with a BART-based generation model to produce 2M utterance-schema pairs and 30K utterance-schema-SQL triples, and pre-trains contextual representations on this synthetic data. By combining a GAP encoder with a RAT-SQL backbone, it achieves Spider dev 71.8% and test 69.7% exact match, setting the SOTA at the time on both Spider and Criteria-to-SQL.

## Progression

This paper is the generation-augmented stage of the **NL-PreLLM-Table** progression — using synthetic question-SQL as a pretraining signal instead of real data. Same-line peers:
- [TAPAS (200405)](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) — origin: weakly supervised table parsing
- [TaBERT (200520)](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) — joint text+table encoding
- [BRIDGE (201223)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) — DB content anchoring
- [TAPEX (210716)](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) — neural SQL execution simulation
- [Table Meets LLM (230522)](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) — the LLM transition point

- **prev** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405
- **prev** [TaBERT: Pretraining for Joint Understanding of Textual and Tabular Data](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) · 200517
- **next** [Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing (BRIDGE)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) · 201223
- **next** [TAPEX: Table Pre-training via Learning a Neural SQL Executor](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) · 210716
- **next** [Table Meets LLM: Can Large Language Models Understand Structured Table Data? A Benchmark and Empirical Study](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) · 230522
- **next** [SADGA: Structure-Aware Dual Graph Aggregation Network for Text-to-SQL](211101_SADGA_Structure_Aware_Dual_Graph_Aggregation.md) · 211101
