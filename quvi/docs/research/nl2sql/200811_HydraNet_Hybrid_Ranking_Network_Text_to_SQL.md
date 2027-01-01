# Hybrid Ranking Network for Text-to-SQL

**Source** Findings of EMNLP 2020 · 2020-08-11 · [original](https://arxiv.org/abs/2008.04759) · Qin Lyu, Kaushik Chakrabarti, Shobhit Hathi, Souvik Kundu, Jianwen Zhang, Zheng Chen (**Microsoft Dynamics 365 AI**)
**Difficulty** L2 · **Verdict** CORE
⚠️ **The title was wrong.** The paper is *"Hybrid Ranking Network for Text-to-SQL"*. The previous H1 — *"HydraNet: Attention-Based Access to Multiple Heterogeneous Encoders for Text-to-SQL"* — appears nowhere and is not a paraphrase of anything in the paper; the filename had the correct title all along.

## Abstract

On WikiSQL, this work proposes a new paradigm called **column-wise ranking**, redefining Text-to-SQL so that, instead of the whole-table encoding used by prior models, **each column is encoded independently together with the question** and then ranked. The key observation is that the Text-to-SQL sub-tasks of BERT-based models are **structurally identical to sentence-pair classification/regression tasks** such as NLI (Natural Language Inference) and STS (Semantic Textual Similarity).

Building on this observation, HydraNet feeds each question-column pair into BERT in the form `[CLS] question [SEP] column_name [SEP]` and constructs a multi-task classifier that simultaneously predicts six SQL sub-tasks. This column-wise approach keeps a consistent input format regardless of table size, and on the [WikiSQL (170831)](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) test set it reaches **83.8 lf / 89.2 ex with RoBERTa-Large and no [execution-guided decoding (180709)](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md)**, and **86.5 lf / 92.2 ex with EG** — the paper's headline, which its conclusion calls the **No.1 result on the WikiSQL leaderboard**. The efficiency argument is that HydraNet on plain BERT-Large-Uncased (83.4/88.6) essentially ties X-SQL on the stronger MT-DNN (83.3/88.7), and beats [SQLOVA (190204)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) on the same base model by ~2.7 lf.

## Progression
- **prev** [SQLNet: Generating Structured Queries From Natural Language Without Reinforcement Learning](171104_SQLNet_Generating_Structured_Queries_Without_RL.md) · 171113
- **prev** [A Comprehensive Exploration on WikiSQL with Table-Aware Word Contextualization (SQLOVA)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) · 190204
- **prev** [X-SQL: Reinforce Schema Representation with Context](190821_X_SQL_Reinforce_Schema_Representation_With_Context.md) · 190821
- **prev** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **prev** [Robust Text-to-SQL Generation with Execution-Guided Decoding](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) · 180709
- **see also** [TypeSQL: Knowledge-based Type-Aware Neural Text-to-SQL Generation](180425_TypeSQL_Knowledge_Based_Type_Aware_Text_to_SQL.md) · 180425
