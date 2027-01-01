# TACO: A Benchmark for Open-Domain Text-to-SQL with Ambiguous and Cross-Database Queries

**Source** arXiv preprint · 2026-06-12 · [original](https://arxiv.org/abs/2606.14201) · Chao Deng, Ju Fan (corr.), Meihao Fan, Yuxin Zhang, Jing Zhang, Xiaoyong Du (**Renmin University of China**) · Yuyu Luo (**HKUST (GZ) / HKUST**) · Qinliang Xue, Min Zhang, Xiaofeng Jia (corr.) (**Beijing Big Data Centre**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Text-to-SQL is the task of translating a natural-language question into SQL executable over a structured database. Most existing benchmarks rest on a **closed-domain** assumption — the schema is predefined (predefined database schema), the question is well-specified, and only a single DB is targeted. Real **open-domain** scenarios, however, present three difficulties — (1) ambiguous questions, (2) questions whose target DB is unspecified (unspecified database), and (3) cross-database querying that spans multiple DBs — and existing benchmarks do not address them.

TACO is a benchmark for **open-domain Text-to-SQL with Ambiguous and Cross-database queries** that fills this gap. It comprises **1,500 real-world Text-to-SQL examples** based on a smart city data service and **13,000 high-quality synthetic examples** generated from large-scale open data portals, spanning diverse domains such as transportation, healthcare, and finance. The authors report that their TACO-SQL approach achieves the best performance, yet a **significant gap** still remains between existing methods and human-written SQL — i.e., it quantitatively reveals that the three axes of open-domain (ambiguity, DB routing, cross-DB join) remain unsolved for current models.

**The headline number: every model tested lands between 6% and 15% execution accuracy.** The best, GPT-o1, reaches only **14.18% / 15.32%**. TACO is by a wide margin the hardest text-to-SQL benchmark in this collection.

## Progression
- **prev** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112 — The step immediately before in the NL2SQL benchmark evolution line — Spider 2.0 keeps the single-DB, DB-specified assumption; TACO breaks it
- **prev** [Text-to-SQL Benchmarks for Enterprise Realities: Under Massive Scopes, Complex Schemas and Scattered Knowledge](250917_Paper_Text_To_SQL_Benchmarks_Enterprise_Realities_DRAG.md) · 250917
- **next** [LakeQuest: A Three-Domain Benchmark for Grounded Question Answering across Data Lakes](260714_Paper_LakeQuest_Three_Domain_Benchmark_Grounded_Question_Answering_Across_Data_Lakes.md) · 260714 — discovery corpus is a weakly structured lake of tables+passages+metadata, not a set of known DBs
- **next** [TSSDA: An Autonomous Agent for Constructing a Time-Series Text-to-SQL Benchmark](261101_Paper_TSSDA_Autonomous_Agent_Constructing_Time_Series_Text_to_SQL_Benchmark.md) · 261101 — TACO built its benchmark by template instantiation over relational DBs; TSSDA's data agent explores a modelled time-series SQL space instead
- **rival** [ABISS: Evaluating Text-to-SQL Systems Through Agent Interaction](260725_Paper_ABISS_Evaluating_Text_To_SQL_Systems_Through_Agent_Interaction.md) · 260725 — static ambiguity dataset vs dynamic interaction simulation for the same problem
- **peer** [UniQL: Towards Dialect-Universal Benchmarking for Text-to-SQL](260606_Paper_UniQL_Towards_Dialect_Universal_Benchmarking_For_Text_To_SQL.md) · 260606 · [CLUES: Disentangling Ambiguity from Instability in Clinical Text-to-SQL](260212_CLUES_Disentangling_Ambiguity_From_Instability.md) · 260212 · [BEAVER: An Enterprise Benchmark for Text-to-SQL](240903_Paper_BEAVER_Enterprise_Benchmark_Text_To_SQL.md) · 240903
- **see also** [Two Surfaces of Ambiguity: Complementary Ambiguity Detection for Text-to-SQL](260831_Paper_Two_Surfaces_Of_Ambiguity_Complementary_Detection_For_Text_To_SQL.md) · 260831
- **see also** [A Vision for Autonomous Data Agent Collaboration: From Query-by-Integration to Query-by-Collaboration](../ontology/260118_Paper_Vision_Autonomous_Data_Agent_Collaboration_Query_By_Collaboration.md) · 260118
