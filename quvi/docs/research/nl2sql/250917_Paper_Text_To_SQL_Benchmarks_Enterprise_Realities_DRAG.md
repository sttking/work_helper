# Text-to-SQL Benchmarks for Enterprise Realities: Under Massive Scopes, Complex Schemas and Scattered Knowledge

**Source** ICLR 2026 (withdrawn) · 2025-09-17 · [original](https://openreview.net/forum?id=gXkIkSN2Ha) · Yuchen Ji, Chengxi Yu, Jie Shi, Xi Cao, Weixin Zhou, Bo Xu, Jiaqing Liang, Hai Chen, Yu Mao, Deqing Yang, Yanghua Xiao (author roster — likely the Fudan University NLP group)
**Difficulty** L2 · **Verdict** CORE
- **Source access**: publicly indexed abstract only — the OpenReview page and PDF sit behind bot verification, so tables, baselines and ablations are unverified.

## Abstract

Motivated by the concern that existing text-to-SQL benchmarks are overly idealized, the paper presents two benchmarks — **BIRD-Ent / Spider-Ent**, which enterprise-ize the academic standards ([BIRD (230504)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) · [Spider (180924)](180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md)) via a cost-effective refinement framework — and a new task paradigm called **DRAG (Dual-Retrieval-Augmented-Generation)**. It enforces three characteristics of enterprise reality: (1) a massive query scope of 4,000+ columns, (2) domain-specific, heavily abbreviated schema names, and (3) **1.5M-token-scale scattered knowledge** dispersed across enterprise documents. SOTA LLM performance plunges to BIRD-Ent 39.1 EX / Spider-Ent 60.5 EX, exposing the gap between academic performance and enterprise demands.

## Progression
- **prev** [BEAVER: An Enterprise Benchmark for Text-to-SQL](240903_Paper_BEAVER_Enterprise_Benchmark_Text_To_SQL.md) · 240903 — DRAG formalizes as dual retrieval the subtask-decomposition bottleneck BEAVER localizes via its oracle-hint gap
- **prev** [Can LLM Already Serve as A Database Interface? A Big Bench for Large-Scale Database Grounded Text-to-SQL (BIRD)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) · 230504 — BIRD → BIRD-Ent enterprise-ization
- **prev** [Spider: A Large-Scale Human-Labeled Dataset for Complex and Cross-Domain Semantic Parsing and Text-to-SQL Task](180924_Spider_Large_Scale_Cross_Domain_Text_to_SQL.md) · 180924 — Spider → Spider-Ent enterprise-ization
- **next** [CSR-RAG: An Efficient Retrieval System for Text-to-SQL on the Enterprise Scale](260110_CSR_RAG_Efficient_Retrieval_Text_to_SQL.md) · 260110
- **next** [TACO: A Benchmark for Open-Domain Text-to-SQL with Ambiguous and Cross-Database Queries](260612_Paper_TACO_Benchmark_Open_Domain_Text_To_SQL_Ambiguous_Cross_Database_Queries.md) · 260612
- **next** [Data Analysis in the Wild: Benchmarking Large Language Models Against Real-World Data Complexities](260707_Paper_Data_Analysis_In_The_Wild_Benchmarking_LLMs_Against_Real_World_Data_Complexities.md) · 260707
- **next** [A Cost-Aware Agentic Architecture for NL-to-SQL over Nested Enterprise Schemas, with a New Benchmark](260904_Paper_A_Cost_Aware_Agentic_Architecture_For_NL_To_SQL_Over_Nested_Enterprise_Schemas_With_A_New_Benchmark.md) · 260904 — DRAG frames enterprise difficulty as dual retrieval; this relocates it to nested-schema depth (Semantic Depth Score)
- **peer** [EntSQL: A Benchmark for Grounding Text-to-SQL in Long-Context Enterprise Knowledge](260602_EntSQL_Grounding_Text_to_SQL_Long_Context_Enterprise_Knowledge.md) · 260602 · [HybridDeepResearch: Enforcing Rigor Across SQL and Web Search for Enterprise Agents](260603_Blog_HybridDeepResearch_Enforcing_Rigor_Across_SQL_And_Web_Search.md) · 260603 · [LakeQuest: A Three-Domain Benchmark for Grounded Question Answering across Data Lakes](260714_Paper_LakeQuest_Three_Domain_Benchmark_Grounded_Question_Answering_Across_Data_Lakes.md) · 260714 · [Benchmarking Text-to-SQL under Role-Based Access Control](260724_Paper_Benchmarking_Text_To_SQL_Under_Role_Based_Access_Control.md) · 260724
