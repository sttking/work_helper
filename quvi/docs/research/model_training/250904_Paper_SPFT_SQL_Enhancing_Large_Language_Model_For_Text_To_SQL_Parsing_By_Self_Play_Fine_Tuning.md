# SPFT-SQL: Enhancing Large Language Model for Text-to-SQL Parsing by Self-Play Fine-Tuning

**Source** EMNLP 2025 Findings · 2025-09-04 · [original](https://arxiv.org/abs/2509.03937) · Yuhao Zhang, Shaoming Duan, Jinhang Su, Chuanyi Liu, Peiyi Han
**Difficulty** L3 · **Verdict** CORE

## Abstract

Self-play fine-tuning (SPIN) turns a weak LLM into a stronger one through competitive interaction between models of different capability, but the paper identifies two ways it fails on text-to-SQL: SPIN generates no new information, and the large number of *correct* SQL queries the opponent model produces during self-play erodes the main model's ability to generate accurate SQL. **SPFT-SQL** repairs both. Before self-play, a **verification-based iterative fine-tuning** stage synthesizes high-quality training data round by round from the database schema and validation feedback, raising the base model while also building a bank of models at varying capability to serve as opponents. During self-play, an **error-driven loss** incentivizes the opponent to emit incorrect outputs, so the main model learns to discriminate correct SQL from the opponent's erroneous SQL rather than being pulled toward duplicates of its own successes. Experiments on **six open-source LLMs and five widely used benchmarks** are reported to outperform existing state-of-the-art methods. The abstract gives no numbers; the delta is the diagnosis of SPIN's text-to-SQL failure modes and the two mechanisms that answer them.

## Progression
- **prev** [Synthesizing Text-to-SQL Data from Weak and Strong LLMs (SENSE)](../nl2sql/240806_SENSE_Synthesizing_Text_to_SQL_Data_Weak_Strong_LLMs.md) · 240806 — Weak/strong model contrast for text-to-SQL preference data; SPFT-SQL turns it into self-play against an opponent bank with an error-driven loss
- **next** [SQL-Zero: Self-Evolving Text-to-SQL](260904_Paper_SQL_Zero_Self_Evolving_Text_To_SQL.md) · 260904 — Text-to-SQL self-play: SPFT-SQL needs labelled data and verification-based synthesis; SQL-Zero runs proposer-solver self-play with zero annotated pairs
- **next** [VCoT-SQL: Enhancing Text-to-SQL Generation through Dual Chain-of-Thought Validation Training](261031_Paper_VCoT_SQL_Enhancing_Text_to_SQL_Generation_Through_Dual_Chain_of_Thought_Validation_Training.md) · 261031 — SPFT-SQL verifies synthesized SQL before self-play; VCoT-SQL moves verification from the answer to each reasoning step
- **peer** [Integrating Reasoning and Generalization in Text-to-SQL via Self-Enhanced Fine-Tuning](../nl2sql/260614_Paper_Integrating_Reasoning_And_Generalization_In_Text_To_SQL_Via_Self_Enhanced_Fine_Tuning.md) · 260614
