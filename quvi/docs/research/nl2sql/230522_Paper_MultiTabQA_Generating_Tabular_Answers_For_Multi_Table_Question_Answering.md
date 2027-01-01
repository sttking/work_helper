# MultiTabQA: Generating Tabular Answers for Multi-Table Question Answering

**Source** ACL 2023 · 2023-05-22 · [original](https://arxiv.org/abs/2305.12820) · Vaishali Pal (University of Amsterdam · Discovery Lab, Elsevier), Andrew Yates, Evangelos Kanoulas, Maarten de Rijke (University of Amsterdam)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Tabular QA of the period answered **over one table and returned a value**. MultiTabQA changes both halves at once: the input is **multiple tables**, and the output is **a table**. The second change is the one that carries the paper — many multi-table questions have answers that are inherently relational (a filtered set, a grouped aggregate), so forcing them into a single span misstates the task. The model is trained end-to-end **without an intermediate logical form**, i.e. it is a neural stand-in for a semantic parser plus executor rather than a parser feeding one. To train it the authors release a **132,645-sample synthetic pre-training corpus** of SQL queries and their tabular answers, generated from **14 templates of increasing complexity** over Spider's databases, and they introduce **table-specific metrics at four granularities** (table / row / column / cell exact match) because a single accuracy number cannot say whether a generated table was wrong in its values, its ordering, or its shape. Evaluated on Spider, Atis and GeoQuery against a `tapex-base` baseline adapted to the multi-table setting.

## Progression
- **prev** [TAPEX: Table Pre-training via Learning a Neural SQL Executor](210716_TAPEX_Table_Pre_Training_Via_Neural_SQL_Executor.md) · 210716 — tapex-base is MultiTabQA's backbone and baseline; single-table neural SQL executor
- **prev** [Spider: A Large-Scale Human-Labeled Dataset for Complex and Cross-Domain Semantic Parsing and Text-to-SQL Task](180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md) · 180924 — synthetic corpus is template-instantiated over Spider's databases
- **next** [MMQA: Evaluating LLMs with Multi-Table Multi-Hop Complex Questions](250424_Paper_MMQA_Evaluating_LLMs_With_Multi_Table_Multi_Hop_Complex_Questions.md) · 250424 — MMQA cites this as the template-over-Spider paradigm it follows
- **peer** [HiTab: A Hierarchical Table Dataset for Question Answering and Natural Language Generation](210815_Paper_HiTab_A_Hierarchical_Table_Dataset_For_Question_Answering_And_Natural_Language_Generation.md) · 210815
- **see also** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803
