# TaBERT: Pretraining for Joint Understanding of Textual and Tabular Data

**Source** ACL 2020 · 2020-05-17 · [original](https://arxiv.org/abs/2005.08314) · Pengcheng Yin, Graham Neubig (Carnegie Mellon University), Wen-tau Yih, Sebastian Riedel (Facebook AI Research)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes TaBERT, a pre-trained language model that learns joint representations of natural-language sentences and (semi-)structured tables.
**Building on [TAPAS(200405)](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md), which opened table pre-training with weakly supervised table parsing, it uses a content snapshot to select and encode rows relevant to the NL utterance, learns a joint text-table representation, and achieves Spider EM 65.2%.**
It is pre-trained on 26 million tables collected from Wikipedia and the WDC Web Table Corpus along with their accompanying English context text, and introduces a new mechanism called the content snapshot for efficiently encoding large tables. It selects the K rows most relevant to the NL utterance, linearizes them, and then exchanges information across rows via vertical self-attention to understand table structure. Achieving the then-SOTA 52.3% (single model) on [WikiTableQuestions (150800)](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) and 65.2% exact match accuracy on Spider text-to-SQL, it is a pioneering work that established the "table-aware pre-training" paradigm.

## Progression

This paper is the second step of the **NL-PreLLM-Table** progression — the evolution from TAPAS's positional-encoding approach to content-snapshot-based joint encoding. Same-line peers:
- [TAPAS (200405)](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) — origin (already listed in the adjacency table)
- [GAP (201218)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) — adds synthetic question-SQL pretraining
- [BRIDGE (201223)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) — strengthens DB content anchoring
- [TAPEX (210716)](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) — Seq2Seq paradigm + SQL execution imitation (already listed in the adjacency table)
- [Table Meets LLM (230522)](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) — the LLM-transition point

- **prev** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405
- **prev** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803
- **next** [Learning Contextual Representations for Semantic Parsing with Generation-Augmented Pre-Training (GAP)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) · 201218
- **next** [Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing (BRIDGE)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) · 201223
- **next** [TAPEX: Table Pre-training via Learning a Neural SQL Executor](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) · 210716
- **next** [Table Meets LLM: Can Large Language Models Understand Structured Table Data? A Benchmark and Empirical Study](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) · 230522
- **next** [GraPPa: Grammar-Augmented Pre-Training for Table Semantic Parsing](200929_GraPPa_Grammar_Augmented_Pre_Training_Table_Semantic_Parsing.md) · 200929
- **next** [UnifiedSKG: Unifying and Multi-Tasking Structured Knowledge Grounding with Text-to-Text Language Models](220116_UnifiedSKG_Unifying_Structured_Knowledge_Grounding.md) · 220116
