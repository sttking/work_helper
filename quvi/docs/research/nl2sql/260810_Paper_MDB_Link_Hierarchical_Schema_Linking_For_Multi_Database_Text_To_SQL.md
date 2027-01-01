# MDB-Link: Hierarchical Schema Linking for Multi-Database Text-to-SQL

**Source** arXiv preprint · 2026-08-10 · [original](https://arxiv.org/abs/2608.09588) · Beiyu Xu, Zhenyu Wu, Jiaoyan Chen, Riza Theresa Batista-Navarro (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The global index construction, the evidence-aggregation function, the exact form of the LLM budget knob, and the latency measurements are reconstructed from the abstract and are **unverified**.

## Abstract

Text-to-SQL research assumes the target database is known. In a real deployment it is not: a question arrives against a **large, heterogeneous collection** of databases and must first be *routed*. The authors study schema linking in that multi-database setting, where the system must locate the target database **and then** construct a compact, SQL-relevant schema for generation. **MDB-Link** is a hierarchical schema-linking framework that (1) retrieves question-relevant **columns** from a **global index** spanning all databases, (2) **aggregates that retrieval evidence upward** to shortlist candidate databases, and (3) uses a **budget-aware LLM** for database reranking, table selection, and column grounding. With Qwen2.5-14B, MDB-Link beats LinkAlign on MMQA, Spider2-Snow, and BIRD-dev on both database localization and column selection, while producing schema subsets close in size to the gold schemas — exact match improves from **16.88 → 51.41** (MMQA), **2.50 → 9.17** (Spider2-Snow), and **12.52 → 38.01** (BIRD-dev). It is also **faster** than both LinkAlign and AutoLink.

## Progression
- **prev** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324 — Bottom-up column evidence + budgeted rerank replaces round-based DB selection
- **prev** [GRAFT: Graph-Matched Retrieval and Fusion of Tables in Data Lakes](260714_Paper_GRAFT_Graph_Matched_Retrieval_And_Fusion_Of_Tables_In_Data_Lakes.md) · 260714
- **prev** [Retrieve Only Relevant Tables Whether Few or Many: Adaptive Table Retrieval Method](260520_Paper_Retrieve_Only_Relevant_Tables_Adaptive_Table_Retrieval.md) · 260520 — MDB-Link moves ATR's adaptive-retrieval knob from set size inside one DB to LLM rerank budget across DBs
- **prev** [MMQA: Evaluating LLMs with Multi-Table Multi-Hop Complex Questions](250424_Paper_MMQA_Evaluating_LLMs_With_Multi_Table_Multi_Hop_Complex_Questions.md) · 250424 — MDB-Link is evaluated on MMQA (EM 16.88 to 51.41)
- **rival** [DBCopilot: Scaling Natural Language Querying to Massive Databases](231206_DBCopilot_Scaling_Natural_Language_Querying_Massive_Databases.md) · 231206 — Index-and-rerank routing vs trained seq2seq router
- **rival** [Finding the Right Tables and Columns: A Benchmark and Corpus-Adaptive Embeddings for SQL Schema Retrieval](260714_Paper_Finding_The_Right_Tables_And_Columns_Benchmark_Corpus_Adaptive_Embeddings_SQL_Schema_Retrieval.md) · 260714 — Structural hierarchy + cost knob vs corpus-adaptive encoder tuning
