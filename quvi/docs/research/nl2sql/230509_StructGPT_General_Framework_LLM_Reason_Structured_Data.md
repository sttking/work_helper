# StructGPT: A General Framework for Large Language Model to Reason over Structured Data

**Source** EMNLP 2023 · 2023-05-16 · [original](https://arxiv.org/abs/2305.09645) · Jinhao Jiang, Kun Zhou, Zican Dong, Keming Ye, Wayne Xin Zhao, Ji-Rong Wen (Renmin University of China / RUC AI Box, University of Electronic Science and Technology of China) — v1 2023-05-16, **last revised v2 2023-10-23** (verified against **v2**, the camera-ready)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/RUCAIBox/StructGPT

## Abstract
Proposes the **Iterative Reading-then-Reasoning (IRR)** framework, which uniformly improves the zero-shot reasoning ability of LLMs over structured data (tables, knowledge graphs, databases). Key idea: instead of placing the entire structured data into the context, repeat a cycle that **extracts only the relevant evidence via a specialized interface (Reading)** and then **has the LLM reason over the extracted information (Reasoning)**. To this end, it designs a three-step **invoking-linearization-generation** procedure that lets the LLM call interfaces and use their results. It shows consistent performance gains over ChatGPT on three tasks — Table QA, KG QA, Text-to-SQL — reaching a level comparable to full-data supervised models.

## Progression
- **next** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **next** [MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) · 231218
- **next** [CHESS: Contextual Harnessing for Efficient SQL Synthesis](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) · 240527
- **next** [Table Meets LLM: Can Large Language Models Understand Structured Table Data? A Benchmark and Empirical Study](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) · 230522
