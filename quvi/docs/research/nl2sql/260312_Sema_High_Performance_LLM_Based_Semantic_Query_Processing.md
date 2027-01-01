# Sema: A High-performance System for LLM-based Semantic Query Processing

**Source** arXiv · 2026-03-12 · [original](https://arxiv.org/abs/2603.11622) · Kangkang Qi, Kangfei Zhao (**Beijing Institute of Technology**); Dongyang Xie, Wenbo Li, Yuanyuan Zhu (**Wuhan University**); Hao Zhang (**CUHK**); Jeffrey Xu Yu (**HKUST Guangzhou**)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/BITQiKangK/SemaSystem.git

## Abstract

A new approach to integrating LLMs into data analytics systems: a semantic query engine that treats **LLM-powered operators as first-class citizens**. Built on top of DuckDB, it introduces **SemaSQL**, a new dialect that lets you embed natural-language expressions directly inside SQL clauses. The optimizer compresses language expressions and infers constraints, while the runtime dynamically reorders operators and applies batching strategies. Across **20 semantic queries** it achieves a **2–10× speedup** over three baseline systems (Lotus, FlockMTL, Palimpzest) "while achieving **competitive** result quality" — _the paper's own word; per-query accuracy is not uniformly preserved._

## Progression
- **prev** [Text2SQL is Not Enough: Unifying AI and Databases with TAG](240827_TAG_Table_Augmented_Generation.md) · 240827
- **next** [SERA: Evaluating LLM-based SEmantic RAnking over Structured Tables](261103_Paper_SERA_Evaluating_LLM_Based_Semantic_Ranking_Over_Structured_Tables.md) · 261103 — Sema optimizes LLM operators for speed at competitive quality; SERA measures the quality side for ranking, where partitioning shifts the cost-quality trade-off without consistently improving accuracy
- **peer** [Demonstrating GenDB: Instance-Optimized and Customized Query Processing Code Generation via LLM Agents](../dba_agent/260722_Paper_Demonstrating_GenDB_Instance_Optimized_And_Customized_Query_Processing_Code_Generation_Via_LLM_Agents.md) · 260722
- **peer** [Semantic Operators: A Declarative Model for Rich, AI-based Data Processing](240716_Paper_Semantic_Operators_Declarative_Model_For_Rich_AI_Based_Data_Processing.md) · 240716
