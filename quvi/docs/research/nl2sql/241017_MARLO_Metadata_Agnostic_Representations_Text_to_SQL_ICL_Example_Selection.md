# Learning Metadata-Agnostic Representations for Text-to-SQL In-Context Example Selection

**Source** arXiv preprint · 2024-10-17 · [original](https://arxiv.org/abs/2410.14049) · Chuhong Mai, Ro-ee Tal, Thahir Mohamed
**Difficulty** L2 · **Verdict** CORE

## Abstract

Observing that **the quality of example selection** strongly determines performance in in-context learning for Text-to-SQL, this work proposes **MARLO** — *"**Metadata-Agnostic Representation Learning for Text-tO-SQL**"* — a technique that aligns natural-language questions and SQL queries in a **shared embedding space**. **In the NL-7 ICL prompting progression, after [DAIL-SQL (230829)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) benchmarked example-selection strategies, this work learns example selection itself via a metadata-agnostic, structure-based embedding.** The core idea is to learn a representation that captures **query structure (querying intent)** without over-depending on database metadata (table names, column names). On the Spider benchmark it achieves **+2.9%p** execution accuracy over general-purpose embeddings and **+0.8%p** over the second-best metadata-masking technique, while keeping inference latency low.

## Progression
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **prev** [ACT-SQL: In-Context Learning for Text-to-SQL with Automatically-Generated Chain-of-Thought](231026_ACT_SQL_Auto_CoT_Text_to_SQL.md) · 231026
- **next** [An Agentic Approach to Metadata Reasoning](260422_Agentic_Approach_Metadata_Reasoning.md) · 260422
- **peer** [Robust Active Learning for Few-Shot Example Selection in Text-to-SQL](260608_Paper_Robust_Active_Learning_Few_Shot_Example_Selection_Text_To_SQL.md) · 260608
