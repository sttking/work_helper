# TabFact: A Large-scale Dataset for Table-based Fact Verification

**Source** ICLR 2020 · 2019-09-05 · [original](https://arxiv.org/abs/1909.02164) · Wenhu Chen, Hongmin Wang, Yunkai Zhang, Hong Wang, Shiyang Li, Xiyou Zhou, William Yang Wang (UC Santa Barbara) · Jianshu Chen (Tencent AI Lab, Bellevue)
**Difficulty** L3 · **Verdict** CORE

## Abstract

The oldest member of this line and the only one whose task is **verification rather than answering**: given a table and a natural-language statement, decide `ENTAILED` or `REFUTED`. **118,275 human-written statements over 16,573 Wikipedia tables.** The reframing matters because a statement is not a question — it can bundle several compound facts that must *all* hold, so verifying it requires **soft linguistic reasoning and hard symbolic reasoning simultaneously**. The authors build two models at opposite poles — **Table-BERT**, which linearizes the table into text and treats the whole thing as natural-language inference, and **LPA (Latent Program Algorithm)**, which parses the statement into a program and executes it against the table — and the headline finding is that **the two poles land within one point of each other (66.1 vs 65.1 test accuracy) and both sit ~26 points below human 92.1**. Neither the neural route nor the symbolic route is the answer.

## Progression
- **prev** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803 — same Wikipedia-table substrate, question-answering instead of statement verification
- **next** [HybridQA: A Dataset of Multi-Hop Question Answering over Tabular and Textual Data](200415_Paper_HybridQA_A_Dataset_Of_Multi_Hop_Question_Answering_Over_Tabular_And_Textual_Data.md) · 200415 — same first author; HybridQA adds linked text to the table-alone substrate
- **next** [Table Meets LLM: Can Large Language Models Understand Structured Table Data? A Benchmark and Empirical Study](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) · 230522 — earliest table-serialization sensitivity measurement (~15pp); Table Meets LLM restates it for LLMs
