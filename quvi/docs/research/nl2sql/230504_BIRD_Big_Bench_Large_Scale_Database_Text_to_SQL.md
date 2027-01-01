# Can LLM Already Serve as A Database Interface? A BIg Bench for Large-Scale Database Grounded Text-to-SQLs

**Source** NeurIPS 2023 · 2023-05-04 · [original](https://arxiv.org/abs/2305.03111) · Jinyang Li, Binyuan Hui, Ge Qu, Jiaxi Yang, Binhua Li, Bowen Li, Bailin Wang, Bowen Qin, Ruiying Geng, Nan Huo, Xuanhe Zhou, Chenhao Ma, Guoliang Li, Kevin C.C. Chang, Fei Huang, Reynold Cheng, Yongbin Li (HKU, Alibaba DAMO Academy, Tsinghua, UIUC)
**Difficulty** L4 · **Verdict** STAR

## Abstract

A real-world-scale NL2SQL benchmark.
**Going beyond [CoSQL(190911)](190911_CoSQL_Conversational_Text_to_SQL_Challenge.md), which defined a conversational task over clean academic DBs, it introduces dirty data, external knowledge, and large-scale DBs to shift the benchmark toward real-world grounding.**
It consists of 12,751 text-to-SQL pairs across 95 databases (33.4GB total) and 37 professional domains (69 train / 11 dev / 15 hidden-test DBs). Compared to Spider, it adds three realistic challenges: **dirty data**, **the need for external knowledge**, and **large-scale DBs**. With a gap of **GPT-4 54.89% vs. human 92.96% on the test set** (ChatGPT+CoT 40.08%), it empirically demonstrates the limits of LLMs, and introduces the **Valid Efficiency Score (VES)** metric, which measures not only accuracy but also query efficiency.

## Progression
- **prev** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803
- **prev** [CoSQL: A Conversational Text-to-SQL Challenge](190911_CoSQL_Conversational_Text_to_SQL_Challenge.md) · 190911
- **prev** [Text-to-SQL in the Wild: A Naturally-Occurring Dataset Based on Stack Exchange Data (SEDE)](210605_SEDE_Text_to_SQL_In_The_Wild_Stack_Exchange.md) · 210609
- **next** [Text-to-SQL Benchmarks for Enterprise Realities: Under Massive Scopes, Complex Schemas and Scattered Knowledge](250917_Paper_Text_To_SQL_Benchmarks_Enterprise_Realities_DRAG.md) · 250917 — BIRD → BIRD-Ent enterprise-ization
- **next** [MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) · 231218
- **next** [Text-to-SQL in the Era of Large Language Models: A Survey](240809_Survey_NL2SQL_With_LLMs_Where_Are_We.md) · 240809
- **next** [BEAVER: An Enterprise Benchmark for Text-to-SQL](240903_Paper_BEAVER_Enterprise_Benchmark_Text_To_SQL.md) · 240903
- **next** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112
- **next** [NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md) · 250315
- **next** [UniQL: Towards Dialect-Universal Benchmarking for Text-to-SQL](260606_Paper_UniQL_Towards_Dialect_Universal_Benchmarking_For_Text_To_SQL.md) · 260606 — UniQL ports the BIRD dev set (1,534 questions, 11 DBs) to 16 dialects
- **next** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118 — audits BIRD Mini-Dev annotations (52.8% error rate)
- **see also** [Semantic Layers for Reliable LLM-Powered Data Analytics: A Paired Benchmark of Accuracy and Hallucination Across Three Frontier Models](260428_Paper_Semantic_Layers_Reliable_LLM_Powered_Data_Analytics_Paired_Benchmark.md) · 260428
