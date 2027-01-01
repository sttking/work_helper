# EntSQL: A Benchmark for Grounding Text-to-SQL in Long-Context Enterprise Knowledge

**Source** arXiv preprint · 2026-06-02 · [original](https://arxiv.org/abs/2606.03363) · Chengxi Liao¹, Tao Xu², Zulong Chen², Chuanfei Xu⁴, Yiyan Wang², Xinyun Wang², Yanlong Zhang², Xiaojun Chen², Zhibo Yang²·³, Zeyi Wen¹ — ¹HKUST (GZ) · ²**Alibaba Group** · ³**Qwen Team** · ⁴Guangdong Laboratory of Artificial Intelligence and Digital Economy (SZ). Liao/Xu equal contribution; Zulong Chen (Alibaba) and Zeyi Wen corresponding.
**Difficulty** L2 · **Verdict** KEEP

## Abstract

EntSQL is an enterprise-centric benchmark that evaluates the ability to convert natural-language queries to SQL by *grounding it in proprietary business documentation*. Existing benchmarks (Spider, BIRD, Spider 2.0) evaluate schema generalization, large-scale DBs and realistic workflows but largely overlook enterprise scenarios where SQL generation depends on **private business knowledge — internal metric definitions, reporting conventions, fiscal-year rules, org/product mappings, management adjustment policies**. EntSQL consists of 1,066 aligned Chinese-English semantic examples across five business domains, with **96.0%** requiring domain knowledge beyond the question and schema and involving complex SQL structures (gold SQL averages **388.7 tokens**, frequent CTEs). **On English inputs**, the best evaluated system reaches only **15.9%** execution accuracy when long-form documents are provided, showing that grounding SQL generation within enterprise context is considerably difficult. The dataset is public on HuggingFace (`XuWave/Rethinking_Enterprise_Text_to_SQL`).

## Progression
- **next** [Data Analysis in the Wild: Benchmarking Large Language Models Against Real-World Data Complexities](260707_Paper_Data_Analysis_In_The_Wild_Benchmarking_LLMs_Against_Real_World_Data_Complexities.md) · 260707
- **rival** [LakeQuest: A Three-Domain Benchmark for Grounded Question Answering across Data Lakes](260714_Paper_LakeQuest_Three_Domain_Benchmark_Grounded_Question_Answering_Across_Data_Lakes.md) · 260714 — knowledge must be discovered among passages rather than injected as long context
- **peer** [Text-to-SQL Benchmarks for Enterprise Realities: Under Massive Scopes, Complex Schemas and Scattered Knowledge](250917_Paper_Text_To_SQL_Benchmarks_Enterprise_Realities_DRAG.md) · 250917 · [BEAVER: An Enterprise Benchmark for Text-to-SQL](240903_Paper_BEAVER_Enterprise_Benchmark_Text_To_SQL.md) · 240903
