# TAPAS: Weakly Supervised Table Parsing via Pre-training

**Source** ACL 2020 · 2020-04-05 · [original](https://arxiv.org/abs/2004.02349) · Jonathan Herzig, Pawel Krzysztof Nowak, Thomas Mueller, Francesco Piccinno, Julian Martin Eisenschlos (Google Research)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes an approach that bypasses generating an intermediate logical form (such as SQL) in question answering over tables. It extends the BERT architecture to fit table encoding, performs pre-training on Wikipedia tables, and then derives answers directly via cell selection + aggregation operator prediction. It can be trained with weak supervision (only the gold denotation), achieving 67.2% on SQA (vs. 55.1% before, +12.1) and 48.7% on WikiTQ transfer learning (SOTA +4.2%p).

## Progression

This paper is the origin of the **NL-PreLLM-Table (Pre-LLM Table-Aware Pretraining)** progression line. Same-line peer successors:
- [TaBERT (200520)](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) — joint text+table encoding, content snapshot
- [GAP (201218)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) — additional pretraining with synthetic question-SQL
- [BRIDGE (201223)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) — DB content anchoring
- [TAPEX (210716)](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) — neural SQL execution as pretraining signal
- [Table Meets LLM (230522)](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) — LLM transition point, in-context table understanding probing

- **prev** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **next** [TaBERT: Pretraining for Joint Understanding of Textual and Tabular Data](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) · 200517
- **next** [Learning Contextual Representations for Semantic Parsing with Generation-Augmented Pre-Training (GAP)](201218_GAP_Generation_Augmented_Pre_Training_Table_Semantic_Parsing.md) · 201218
- **next** [Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing (BRIDGE)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) · 201223
- **next** [TAPEX: Table Pre-training via Learning a Neural SQL Executor](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) · 210716
- **next** [UnifiedSKG: Unifying and Multi-Tasking Structured Knowledge Grounding with Text-to-Text Language Models](220116_UnifiedSKG_Unifying_Structured_Knowledge_Grounding.md) · 220116
- **next** [Table Meets LLM: Can Large Language Models Understand Structured Table Data? A Benchmark and Empirical Study](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) · 230522
- **next** [GraPPa: Grammar-Augmented Pre-Training for Table Semantic Parsing](200929_GraPPa_Grammar_Augmented_Pre_Training_Table_Semantic_Parsing.md) · 200929
- **next** [HiTab: A Hierarchical Table Dataset for Question Answering and Natural Language Generation](210815_Paper_HiTab_A_Hierarchical_Table_Dataset_For_Question_Answering_And_Natural_Language_Generation.md) · 210815 — TAPAS is the table-pretraining baseline HiTab evaluates and diagnoses
- **next** [MultiHiertt: Numerical Reasoning over Multi Hierarchical Tabular and Textual Data](220603_Paper_MultiHiertt_Numerical_Reasoning_Over_Multi_Hierarchical_Tabular_And_Textual_Data.md) · 220603
- **next** [TAT-QA: A Question Answering Benchmark on a Hybrid of Tabular and Textual Content in Finance](210517_Paper_TAT_QA_A_Question_Answering_Benchmark_On_A_Hybrid_Of_Tabular_And_Textual_Content_In_Finance.md) · 210517 — TaPas evaluated as a TAT-QA baseline at 22.8 F1
- **see also** [HybridQA: A Dataset of Multi-Hop Question Answering over Tabular and Textual Data](200415_Paper_HybridQA_A_Dataset_Of_Multi_Hop_Question_Answering_Over_Tabular_And_Textual_Data.md) · 200415
