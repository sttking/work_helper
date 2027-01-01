# MultiHiertt: Numerical Reasoning over Multi Hierarchical Tabular and Textual Data

**Source** ACL 2022 · 2022-06-03 · [original](https://arxiv.org/abs/2206.01347) · Yilun Zhao (Yale University) · Yunxiang Li (The Chinese University of Hong Kong) · Chenying Li (Northeastern University) · Rui Zhang (Penn State University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Hybrid QA benchmarks over text + tables (TAT-QA, FinQA) each put **one flat table** in a document, so they cannot pose multi-step numerical reasoning that crosses **several hierarchical tables**. **Where [HiTab (210815)](210815_Paper_HiTab_A_Hierarchical_Table_Dataset_For_Question_Answering_And_Natural_Language_Generation.md) isolated hierarchical addressing inside *one* table and answered it with a region-based logical form, MultiHiertt holds the hierarchy and adds two variables on top — table multiplicity and surrounding prose — so the difficulty moves from grammar to *evidence integration*, and it is the first of the pair to publish a human baseline.** MultiHiertt is built from financial reports to close that: **10,440 QA pairs over 2,513 documents**, each with **3.89 tables on average** and ~1,646 words of surrounding prose, where most tables are hierarchical and the answer often requires combining facts from more than one of them plus the text. It ships fine-grained annotations of the **reasoning program** and the **supporting facts**. The paper's own model, **MT2Net**, retrieves supporting facts from tables and text and then runs a symbolic reasoning module over them, reaching **36.22 EM / 38.43 F1** on test — against **human expert 83.12 EM / 87.03 F1**.

## Progression
- **prev** [HiTab: A Hierarchical Table Dataset for Question Answering and Natural Language Generation](210815_Paper_HiTab_A_Hierarchical_Table_Dataset_For_Question_Answering_And_Natural_Language_Generation.md) · 210815 — MultiHiertt adds table multiplicity + surrounding prose to HiTab's hierarchy
- **prev** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803
- **prev** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405
- **prev** [TAT-QA: A Question Answering Benchmark on a Hybrid of Tabular and Textual Content in Finance](210517_Paper_TAT_QA_A_Question_Answering_Benchmark_On_A_Hybrid_Of_Tabular_And_Textual_Content_In_Finance.md) · 210517 — MultiHiertt names TAT-QA's single-flat-table limit as the gap it opens
- **prev** [HybridQA: A Dataset of Multi-Hop Question Answering over Tabular and Textual Data](200415_Paper_HybridQA_A_Dataset_Of_Multi_Hop_Question_Answering_Over_Tabular_And_Textual_Data.md) · 200415 — same hybrid-document lineage; MultiHiertt adds hierarchy and table multiplicity
- **prev** [FinQA: A Dataset of Numerical Reasoning over Financial Data](210901_Paper_FinQA_A_Dataset_Of_Numerical_Reasoning_Over_Financial_Data.md) · 210901 — MultiHiertt names FinQA's single-flat-table limit as its gap; FinQANet is its baseline at 31.72 EM
- **peer** [MMQA: Evaluating LLMs with Multi-Table Multi-Hop Complex Questions](250424_Paper_MMQA_Evaluating_LLMs_With_Multi_Table_Multi_Hop_Complex_Questions.md) · 250424
