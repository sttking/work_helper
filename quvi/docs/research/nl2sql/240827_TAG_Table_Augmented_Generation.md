# Text2SQL is Not Enough: Unifying AI and Databases with TAG

**Source** arXiv · 2024-08-27 · [original](https://arxiv.org/abs/2408.14717) · Asim Biswal¹\*, Liana Patel²\*, Siddharth Jha¹, Amog Kamsetty¹, Shu Liu¹, Joseph E. Gonzalez¹, Carlos Guestrin², Matei Zaharia¹ (¹**UC Berkeley**, ²**Stanford University**; \*equal contribution)
**Difficulty** L3 · **Verdict** CORE
> **Provenance note.** Zaharia and Gonzalez are Databricks-affiliated, and the paper's motivating anecdote is explicitly drawn from "internal workloads and customers at Databricks" — but the institutional bylines are UC Berkeley and Stanford, and the sponsor list is broad (Accenture, AMD, Anyscale, Cisco, Google, IBM, Intel, Meta, Microsoft, MBZUAI, NVIDIA, Samsung SDS, SAP, VMware). The hand-written TAG pipelines are built on **LOTUS**, authored by the same group (Patel, Jha, Guestrin, Zaharia) — the "winning" system is the authors' own runtime.

## Abstract

Raises the problem that existing text-to-SQL and RAG cover only a tiny fraction of user questions, and proposes the **Table-Augmented Generation (TAG)** paradigm. It integrates LLM reasoning and the DB system in three stages (query synthesis → query execution → answer generation), of which Text2SQL and RAG are special cases. On the authors' new 80-query benchmark, all four baselines **never surpass 20% exact match**, while **hand-written** TAG pipelines built on the LOTUS runtime reach **55% overall exact match** — a **20–65 percentage-point** improvement — at **up to 3.1× lower execution time** (2.94 s avg. for TAG vs. 9.08 s for the slowest baseline, Text2SQL + LM; against the *fastest* baseline, RAG at 3.23 s, the margin is only ~1.1×). The paper frames this as evidence of a research opportunity, not as a working system: the TAG pipelines are expert-authored per query, not automatically synthesized.

## Progression
- **next** [Sema: A High-performance System for LLM-based Semantic Query Processing](260312_Sema_High_Performance_LLM_Based_Semantic_Query_Processing.md) · 260312
- **rival** [CHIEF: Cost-Efficient Hybrid Text-to-Query Execution-in-the-loop Framework over EHR Tables and Clinical Notes](261212_Paper_CHIEF_Cost_Efficient_Hybrid_Text_To_Query_Execution_In_The_Loop_Framework_Over_EHR_Tables_And_Clinical_Notes.md) · 261212 — LLM reasoning over retrieved rows (TAG on LOTUS) vs the LLM writing queries and seeing only scalars and bounded samples (75x fewer tokens than BlendSQL)
- **peer** [Semantic Operators: A Declarative Model for Rich, AI-based Data Processing](240716_Paper_Semantic_Operators_Declarative_Model_For_Rich_AI_Based_Data_Processing.md) · 240716
