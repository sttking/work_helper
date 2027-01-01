# Compositional Semantic Parsing on Semi-Structured Tables

**Source** ACL 2015 · 2015-08-03 · [original](https://arxiv.org/abs/1508.00305) · Panupong Pasupat, Percy Liang (Stanford NLP)
**Difficulty** L4 · **Verdict** CORE
> ✅ Dataset figures exact (**22,033** questions, **2,108** tables) and the method description — lambda DCS, floating parser, type constraints, denotation-only supervision — is faithful.
> 🔴 **But the results tables were largely wrong**: three of four baseline rows misstated, a feature-ablation figure presented as a "Keyword Baseline", the anchored-parser comparison **inverted**, and an entire per-question-type accuracy table that **does not exist in the paper**.

## Abstract

This paper proposes WikiTableQuestions (WTQ), the first large-scale benchmark for compositional semantic parsing over semi-structured tables. It constructs 22,033 natural-language questions over 2,108 HTML tables extracted from Wikipedia, where the questions require the composition of multiple operations such as comparison, superlatives, and aggregation. Whereas prior semantic parsing research focused on simple questions over a fixed knowledge base such as Freebase, this work simultaneously expands the breadth of the knowledge source (arbitrary web tables) and logical compositionality. It proposes a Lambda DCS (dependency-based compositional semantics)-based logical form and a type-constrained floating parser, achieving 37.0% accuracy.

## Progression
- **next** [Can LLM Already Serve as A Database Interface? A Big Bench for Large-Scale Database Grounded Text-to-SQL (BIRD)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) · 230504
- **next** [Large Language Models are Versatile Decomposers: Decompose Evidence and Questions for Table-based Reasoning](230131_Paper_Large_Language_Models_Are_Versatile_Decomposers_Decompose_Evidence_And_Questions_For_Table_Based_Reasoning.md) · 230131 — benchmark DATER evaluates on (origin)
- **next** [TAPEX: Table Pre-training via Learning a Neural SQL Executor](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) · 210716
- **next** [UnifiedSKG: Unifying and Multi-Tasking Structured Knowledge Grounding with Text-to-Text Language Models](220116_UnifiedSKG_Unifying_Structured_Knowledge_Grounding.md) · 220116
- **next** [TaBERT: Pretraining for Joint Understanding of Textual and Tabular Data](200520_TaBERT_Pretraining_Joint_Understanding_Textual_Tabular_Data.md) · 200517
- **next** [LEVER: Learning to Verify Language-to-Code Generation with Execution](230214_LEVER_Learning_To_Verify_Language_to_Code_Generation.md) · 230216
- **next** [DataFactory: Collaborative Multi-Agent Framework for Advanced Table Question Answering](260310_DataFactory_Collaborative_Multi_Agent_Table_QA.md) · 260310
- **next** [HiTab: A Hierarchical Table Dataset for Question Answering and Natural Language Generation](210815_Paper_HiTab_A_Hierarchical_Table_Dataset_For_Question_Answering_And_Natural_Language_Generation.md) · 210815 — flat-table QA whose row-as-record logical form HiTab replaces with regions
- **next** [MultiHiertt: Numerical Reasoning over Multi Hierarchical Tabular and Textual Data](220603_Paper_MultiHiertt_Numerical_Reasoning_Over_Multi_Hierarchical_Tabular_And_Textual_Data.md) · 220603
- **next** [MMQA: Evaluating LLMs with Multi-Table Multi-Hop Complex Questions](250424_Paper_MMQA_Evaluating_LLMs_With_Multi_Table_Multi_Hop_Complex_Questions.md) · 250424
- **next** [HybridQA: A Dataset of Multi-Hop Question Answering over Tabular and Textual Data](200415_Paper_HybridQA_A_Dataset_Of_Multi_Hop_Question_Answering_Over_Tabular_And_Textual_Data.md) · 200415 — same Wikipedia tables, table-alone; HybridQA measures that at 8.3 EM
- **next** [TabFact: A Large-scale Dataset for Table-based Fact Verification](190905_Paper_TabFact_A_Large_Scale_Dataset_For_Table_Based_Fact_Verification.md) · 190905 — same Wikipedia-table substrate, question-answering instead of statement verification
- **see also** [TAT-QA: A Question Answering Benchmark on a Hybrid of Tabular and Textual Content in Finance](210517_Paper_TAT_QA_A_Question_Answering_Benchmark_On_A_Hybrid_Of_Tabular_And_Textual_Content_In_Finance.md) · 210517 · [MultiTabQA: Generating Tabular Answers for Multi-Table Question Answering](230522_Paper_MultiTabQA_Generating_Tabular_Answers_For_Multi_Table_Question_Answering.md) · 230522
