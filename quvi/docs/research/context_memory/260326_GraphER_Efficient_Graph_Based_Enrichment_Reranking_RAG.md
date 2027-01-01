# GraphER: An Efficient Graph-Based Enrichment and Reranking Method for RAG

**Source** arXiv · 2026-03-26 · [original](https://arxiv.org/abs/2603.24925) · Ruizhong Miao, Yuying Wang, Rongguang Wang, Chenyang Li, Tao Sheng, Sujith Ravi, Dan Roth (**Oracle AI**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Semantic search in RAG systems is often insufficient for complex information needs where the relevant evidence is scattered across multiple sources. The prior approach of agentic retrieval expands the search space through additional query generation, but it fails to exploit the organizational structure of the data and is inefficient due to its iterative exploration. Knowledge-graph-based approaches model non-semantic relationships via graph edges, but they incur high maintenance costs and are incompatible with production vector stores. This paper proposes **GraphER**, a graph-based enrichment and reranking method that captures various forms of proximity beyond semantic similarity. During offline indexing it enriches data objects independently, and at query time it performs graph-based reranking over the candidate objects. Because no knowledge graph is required, it integrates seamlessly with standard vector stores, is retriever-agnostic, and adds negligible latency overhead. Its effectiveness is demonstrated across multiple retrieval benchmarks.

⚠️ **The paper's motivating example is table retrieval for SQL generation — i.e. QUVI's `TABLE_SELECTOR` problem, stated almost verbatim.** Figure 1: a question needs three tables (Customers, Orders, Stores); semantic search ranks Stores and Orders highly but **Customers does not appear in the top-5**, "because the Customers table, despite being integral to generating the correct SQL command, is **semantically distant from the question**. Furthermore, its **foreign-key relationship** with the Orders table, which indicates that the two tables are frequently used together, is **not captured by semantic search**." The two diagnosed causes are that encoders are **point-wise rankers** scoring each query-document pair in isolation, and that semantic proximity does not capture the corpus's organizational structure.

⚠️ **The scope condition is explicit and favourable to QUVI**: agentic retrieval "is well-suited for retrieving information from **external, open-ended environments** (e.g. web search), where the data organization is largely unknown"; but "for **private or enterprise databases where users do have control over the organization of the available data**, these methods are limited by their inefficiency, since they do not leverage the existing data organization."

⚠️ **Evaluated on Spider 1.0, BIRD and Beaver among others** — text-to-SQL table retrieval is one of the three task types, not an aside.

## Progression
- **next** [STAR: Semantic-Tuned and Tail-Adaptive Retriever for Graph-Augmented Generation](260520_Paper_STAR_Semantic_Tuned_Tail_Adaptive_Retriever_Graph_Augmented_Generation.md) · 260520
- **next** [DOTRAG: Retrieval-Time Reasoning Along Paths](260520_Paper_DOTRAG_Retrieval_Time_Reasoning_Along_Paths.md) · 260520
- **next** [Query-Aware Flow Diffusion for Graph-Based RAG with Retrieval Guarantees](260520_Paper_Query_Aware_Flow_Diffusion_Graph_RAG_Retrieval_Guarantees.md) · 260520
- **peer** [SAG: SQL-Retrieval Augmented Generation with Query-Time Dynamic Hyperedges](260614_Paper_SAG_SQL_Retrieval_Augmented_Generation_With_Query_Time_Dynamic_Hyperedges.md) · 260614
