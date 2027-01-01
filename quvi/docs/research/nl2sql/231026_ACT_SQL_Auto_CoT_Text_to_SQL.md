# ACT-SQL: In-Context Learning for Text-to-SQL with Automatically-Generated Chain-of-Thought

**Source** EMNLP 2023 · 2023-10-26 · [original](https://arxiv.org/abs/2310.17342) · Hanchong Zhang, Ruisheng Cao, Lu Chen, Hongshen Xu, Kai Yu (Shanghai Jiao Tong University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**In the line where [DIN-SQL(230421)](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) systematized manual decomposition and [DAIL-SQL (230829)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) systematized prompt optimization,** this paper proposes a method to **automatically generate Chain-of-Thought (CoT) examples** for Text-to-SQL. Without manual CoT annotation, it leverages an LLM to generate auto-CoT exemplars and performs efficient ICL with a single API call per query. It can be extended to multi-turn contexts, and achieves SOTA among ICL methods on Spider dev.

## Progression
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421
- **prev** [C3: Zero-shot Text-to-SQL with ChatGPT](230714_C3_Zero_Shot_Text_to_SQL_With_ChatGPT.md) · 230714
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **next** [Learning Metadata-Agnostic Representations for Text-to-SQL In-Context Example Selection](241017_MARLO_Metadata_Agnostic_Representations_Text_to_SQL_ICL_Example_Selection.md) · 241017
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830 — SQL-of-Thought benchmarks against ACT-SQL's Spider figure in its comparison table
