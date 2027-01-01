# Combining Small Language Models and Large Language Models for Zero-Shot NL2SQL

**Source** PVLDB 2024 · 2023-06-15 · [original](https://arxiv.org/abs/2306.08891) · Zihui Gu, Ju Fan, Songyue Zhang, Yuxin Zhang, Xiaoyong Du (**Renmin University of China**) · Nan Tang (**QCRI, HBKU Qatar**) · Zui Chen, Guoliang Li (**Tsinghua University**) · Lei Cao (**University of Arizona / MIT**) · Sam Madden (**MIT CSAIL**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

A hybrid NL2SQL framework combining an SLM (T5-3B) and an LLM (ChatGPT). It proposes a 2-stage pipeline in which the SLM generates an SQL sketch (SELECT, FROM, KEYWORDS) via database-aware serialization, and the LLM fills in the parts requiring complex reasoning, such as the WHERE clause, to complete it. Candidates are ranked via question-aware alignment, and predicates are refined with a 3-stage multi-level value matching. Achieves zero-shot execution accuracy gains of **3.2%–13%** over PLM-based methods and **10%–20%** over LLM-based methods.

## Progression
- **prev** [KaggleDBQA: Realistic Evaluation of Text-to-SQL Parsers](210622_KaggleDBQA_Realistic_Evaluation_Text_to_SQL.md) · 210622
- **prev** [Dr.Spider: A Diagnostic Evaluation Benchmark towards Text-to-SQL Robustness](230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md) · 230121
- **next** [Blar-SQL: Faster, Stronger, Smaller NL2SQL](240104_Blar_SQL_Faster_Stronger_Smaller_NL2SQL.md) · 240104
