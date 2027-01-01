# An Agentic Approach to Metadata Reasoning

**Source** arXiv preprint · 2026-04-22 · [original](https://arxiv.org/abs/2604.20144) · Jiani Zhang, Sercan Ö. Arık, Cosmin Arad, Fatma Özcan, Alon Halevy — **all five at Google** (`@google.com`). Vendor provenance: the system is built on Gemini-3-Flash + `text-embedding-005` + Google's ADK agent framework, and the "enterprise vector-search engine" used as the baseline is Google's own; read the +32pp margin as a Google-stack-internal comparison.
**Difficulty** L2 · **Verdict** CORE

## Abstract

When an LLM-driven autonomous agent performs a multi-step analytical task, the biggest bottleneck is not its reasoning ability but the step of **identifying and selecting the correct data source**. This paper proposes an agentic system called Metadata Reasoner, in which a table-search engine retrieves candidate tables and the agent consults metadata aspects step by step to autonomously determine a minimal yet sufficient set of data sources. It achieves an average F1 of 83.16% on KramaBench — a 32 percentage-point advantage over the baseline — and on synthetic BIRD it shows an average F1 of 85.5% and a 99% low-quality avoidance rate. In other words, by reframing NL2SQL's schema-linking step as an agent loop, it also secures robustness against redundant and degraded sources.

## Progression
- **prev** [Learning Metadata-Agnostic Representations for Text-to-SQL In-Context Example Selection](241017_MARLO_Metadata_Agnostic_Representations_Text_to_SQL_ICL_Example_Selection.md) · 241017
- **next** [GRAFT: Graph-Matched Retrieval and Fusion of Tables in Data Lakes](260714_Paper_GRAFT_Graph_Matched_Retrieval_And_Fusion_Of_Tables_In_Data_Lakes.md) · 260714
- **next** [Finding the Right Tables and Columns: A Benchmark and Corpus-Adaptive Embeddings for SQL Schema Retrieval](260714_Paper_Finding_The_Right_Tables_And_Columns_Benchmark_Corpus_Adaptive_Embeddings_SQL_Schema_Retrieval.md) · 260714
