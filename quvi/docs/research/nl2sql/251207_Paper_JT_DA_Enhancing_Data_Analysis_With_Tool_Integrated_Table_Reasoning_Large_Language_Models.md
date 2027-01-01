# JT-DA: Enhancing Data Analysis with Tool-Integrated Table Reasoning Large Language Models

**Source** arXiv preprint · 2025-12-07 · [original](https://arxiv.org/abs/2512.06859) · Ce Chi, Xing Wang, Zhendong Wang, Xiaofan Liu, Ce Li, Zhiyan Song, Chen Zhao, Kexin Yang, Boshen Shi, Jingjing Yang, Chao Deng, Junlan Feng (Jiutian Research, China Mobile, Beijing, China)
**Difficulty** L3 · **Verdict** KEEP

## Abstract

Proposes **JT-DA-8B (JiuTian Data Analyst 8B)**, a specialized LLM for complex table reasoning. To address the lack of high-quality supervision in tabular reasoning, it gathers 29 public table QA datasets and 3 million tables to build a training corpus composed of 34 well-defined table reasoning tasks, and creates an automatic pipeline that generates realistic multi-step analysis tasks. The model is optimized by applying SFT and RL on top of **JT-Coder-8B**, an 8B decoder-only foundation model trained from scratch. At inference time it uses a 4-stage workflow of **table preprocessing → table sensing → tool-integrated reasoning → prompt engineering** to improve interpretability and execution accuracy. Of these, the most direct contribution to this collection is the way it represents a large table when feeding it into the LLM context via **table sensing** — instead of giving the entire rows wholesale, it compresses to column headers + inferred per-column data type + per-column missing-value count + table dimensions (row count, column count) + a small set of sample rows.

## Progression
- **prev** [MTIR-SQL: Multi-Turn Tool-Integrated Reasoning RL for Text-to-SQL](251025_MTIR_SQL_Multi_Turn_Tool_Integrated_Reasoning_RL.md) · 251025
- **next** [DataFactory: Collaborative Multi-Agent Framework for Advanced Table Question Answering](260310_DataFactory_Collaborative_Multi_Agent_Table_QA.md) · 260310
- **peer** [Table Meets LLM: Can Large Language Models Understand Structured Table Data? A Benchmark and Empirical Study](230522_Table_Meets_LLM_Can_Large_Language_Models_Understand_Structured_Table_Data.md) · 230522 · [Which Table Format Do LLMs Understand Best? (11 Formats)](../context_memory/250930_Which_Table_Format_LLMs_Understand_Best.md) · 250930
