# HybridQA: A Dataset of Multi-Hop Question Answering over Tabular and Textual Data

**Source** Findings of EMNLP 2020 · 2020-04-15 · [original](https://arxiv.org/abs/2004.07347) · Wenhu Chen, Hanwen Zha, Zhiyu Chen, Wenhan Xiong, Hong Wang, William Wang (University of California, Santa Barbara)
**Difficulty** L3 · **Verdict** CORE

## Abstract

QA datasets of the period were **homogeneous** — a question was answered from text alone, or from a KB/table alone — while real knowledge is distributed across forms, so a homogeneous system has a coverage problem it cannot see. HybridQA is the first large-scale dataset built so that **neither form alone suffices**: every question is aligned with a Wikipedia table *and* the free-form passages hyperlinked from that table's cells, and is designed to be **unanswerable** without aggregating both. **69,611 questions over 13,000 tables and 293,269 passages.** The paper's own measurement is the point of the design: a table-only model reaches **8.3 EM** and a passage-only model **19.1 EM**, while the hybrid HYBRIDER reaches **43.8 EM** — against **human 88.2 EM**. This is the origin of the hybrid table+text lineage that [TAT-QA (210517)](210517_Paper_TAT_QA_A_Question_Answering_Benchmark_On_A_Hybrid_Of_Tabular_And_Textual_Content_In_Finance.md) then moves into finance and [MultiHiertt (220603)](220603_Paper_MultiHiertt_Numerical_Reasoning_Over_Multi_Hierarchical_Tabular_And_Textual_Data.md) extends to many hierarchical tables per document.

## Progression
- **prev** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803 — same Wikipedia tables, table-alone; HybridQA measures that at 8.3 EM
- **prev** [TabFact: A Large-scale Dataset for Table-based Fact Verification](190905_Paper_TabFact_A_Large_Scale_Dataset_For_Table_Based_Fact_Verification.md) · 190905 — same first author; HybridQA adds linked text to the table-alone substrate
- **next** [TAT-QA: A Question Answering Benchmark on a Hybrid of Tabular and Textual Content in Finance](210517_Paper_TAT_QA_A_Question_Answering_Benchmark_On_A_Hybrid_Of_Tabular_And_Textual_Content_In_Finance.md) · 210517 — TAT-QA moves hybrid QA to finance and makes 42% of answers computed; HYBRIDER drops to 7.5 F1 there
- **next** [MultiHiertt: Numerical Reasoning over Multi Hierarchical Tabular and Textual Data](220603_Paper_MultiHiertt_Numerical_Reasoning_Over_Multi_Hierarchical_Tabular_And_Textual_Data.md) · 220603 — same hybrid-document lineage; MultiHiertt adds hierarchy and table multiplicity
- **see also** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405 · [FinQA: A Dataset of Numerical Reasoning over Financial Data](210901_Paper_FinQA_A_Dataset_Of_Numerical_Reasoning_Over_Financial_Data.md) · 210901
