# HiTab: A Hierarchical Table Dataset for Question Answering and Natural Language Generation

**Source** ACL 2022 · 2021-08-15 · [original](https://arxiv.org/abs/2108.06712) · Zhoujun Cheng (Shanghai Jiao Tong University) · Haoyu Dong, Ran Jia, Yan Gao, Shi Han, Jian-Guang Lou, Dongmei Zhang (Microsoft Research Asia) · Zhiruo Wang (Carnegie Mellon University) · Jiaqi Guo (Xi'an Jiaotong University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Table reasoning research had settled on **flat** tables — one header row, rows as records, columns as attributes — but the tables people actually publish are **hierarchical**: nested top and left header trees, where a cell is addressed by a path through both. HiTab is the first dataset to study QA *and* NLG over hierarchical tables at depth: **3,597 tables / 10,672 QA pairs and descriptive sentences**, of which **98.1% are hierarchical**. Its construction inverts the usual crowdsourcing order — instead of asking annotators to invent questions, it **extracts real analyst-authored sentences** from statistical reports (Statistics Canada, NSF) and revises them into questions, so the reasoning demanded is the reasoning a domain professional actually performed. It adds **fine-grained entity and quantity alignment** annotations (which text spans map to which cells, and by what formula). The paper contributes a **hierarchy-aware logical form** operating on *regions* rather than rows, and **partially supervised training** that uses the alignment annotations to prune spurious programs.

## Progression
- **prev** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405 — TAPAS is the table-pretraining baseline HiTab evaluates and diagnoses
- **prev** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803 — flat-table QA whose row-as-record logical form HiTab replaces with regions
- **next** [MultiHiertt: Numerical Reasoning over Multi Hierarchical Tabular and Textual Data](220603_Paper_MultiHiertt_Numerical_Reasoning_Over_Multi_Hierarchical_Tabular_And_Textual_Data.md) · 220603 — MultiHiertt adds table multiplicity + surrounding prose to HiTab's hierarchy
- **peer** [MultiTabQA: Generating Tabular Answers for Multi-Table Question Answering](230522_Paper_MultiTabQA_Generating_Tabular_Answers_For_Multi_Table_Question_Answering.md) · 230522 · [FinQA: A Dataset of Numerical Reasoning over Financial Data](210901_Paper_FinQA_A_Dataset_Of_Numerical_Reasoning_Over_Financial_Data.md) · 210901
- **see also** [TAT-QA: A Question Answering Benchmark on a Hybrid of Tabular and Textual Content in Finance](210517_Paper_TAT_QA_A_Question_Answering_Benchmark_On_A_Hybrid_Of_Tabular_And_Textual_Content_In_Finance.md) · 210517
