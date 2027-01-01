# TAT-QA: A Question Answering Benchmark on a Hybrid of Tabular and Textual Content in Finance

**Source** ACL 2021 · 2021-05-17 · [original](https://arxiv.org/abs/2105.07624) · Fengbin Zhu (National University of Singapore · 6Estates Pte Ltd), Wenqiang Lei (NUS), Youcheng Huang (Sichuan University), Chao Wang (6Estates Pte Ltd), Shuo Zhang (Bloomberg), Jiancheng Lv (Sichuan University), Fuli Feng (NUS), Tat-Seng Chua (NUS)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Where [HybridQA (200415)](200415_Paper_HybridQA_A_Dataset_Of_Multi_Hop_Question_Answering_Over_Tabular_And_Textual_Data.md) established that table+text heterogeneity is a distinct task on Wikipedia, TAT-QA moves it into **finance**, where the second hard property arrives: the answers are mostly *computed*, not retrieved. Built from **182 real financial reports** — **2,757 hybrid contexts and 16,552 QA pairs**, annotated by ~30 finance-major students over three months. **Arithmetic is 6,964 of the 16,552 questions**, and each answer carries an annotated **derivation** (an arithmetic expression or an item set) so the reasoning is inspectable rather than only scored. The paper's distinctive annotation is **scale** — whether a number means thousand / million / billion / percent — which is stated in a header or in the surrounding prose and is *not recoverable from the cell*. Their TAGOP model tags supporting cells and spans and then applies a fixed operator set, reaching **58.0% F1 against expert human 90.8%**.

## Progression
- **prev** [HybridQA: A Dataset of Multi-Hop Question Answering over Tabular and Textual Data](200415_Paper_HybridQA_A_Dataset_Of_Multi_Hop_Question_Answering_Over_Tabular_And_Textual_Data.md) · 200415 — TAT-QA moves hybrid QA to finance and makes 42% of answers computed; HYBRIDER drops to 7.5 F1 there
- **prev** [TAPAS: Weakly Supervised Table Parsing via Pre-training](200405_TAPAS_Weakly_Supervised_Table_Parsing_Via_Pre_Training.md) · 200405 — TaPas evaluated as a TAT-QA baseline at 22.8 F1
- **next** [MultiHiertt: Numerical Reasoning over Multi Hierarchical Tabular and Textual Data](220603_Paper_MultiHiertt_Numerical_Reasoning_Over_Multi_Hierarchical_Tabular_And_Textual_Data.md) · 220603 — MultiHiertt names TAT-QA's single-flat-table limit as the gap it opens
- **peer** [FinQA: A Dataset of Numerical Reasoning over Financial Data](210901_Paper_FinQA_A_Dataset_Of_Numerical_Reasoning_Over_Financial_Data.md) · 210901
- **see also** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803 · [HiTab: A Hierarchical Table Dataset for Question Answering and Natural Language Generation](210815_Paper_HiTab_A_Hierarchical_Table_Dataset_For_Question_Answering_And_Natural_Language_Generation.md) · 210815
