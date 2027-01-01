# Sizing Lakebase Search: lessons from a real app and 4 million passages

**Source** Databricks · 2026-10-15 · [original](https://www.databricks.com/blog/sizing-lakebase-search-lessons-real-app-and-4-million-passages) · Philipp Tiefenbacher
**Difficulty** L3 · **Verdict** CORE

## Summary
- Hybrid search (IVF+RaBitQ vectors, BM25, RRF) runs as Postgres extensions inside the app database, serving a search bar and an MCP agent tool from one SQL statement and one permission model.
- Cache hit rate follows the ratio of file cache to vector-index size, not corpus size; each storage miss costs about 0.3 ms, so size compute from the index.
- Cutting candidates from 1,000 to 200 keeps 90.5% of the top 10 at a third of the page reads; past 8 CU the app's workers, not the database, become the limit.

## Progression
- **prev** [Is grep all you need? Lexical VS Semantic Search for Agents](260526_Blog_Is_Grep_All_You_Need_Lexical_Vs_Semantic_Search_For_Agents.md) · 260526 — the lexical-plus-semantic hybrid prescribed for agents, served inside the app database behind an MCP tool and sized from the vector index
- **prev** [Less can be More: Relieving RAG Bottlenecks via Evidence Frontloading and Pressure-Adaptive Budgeting](260825_Paper_Less_Can_Be_More_Relieving_RAG_Bottlenecks_Via_Evidence_Frontloading_And_Pressure_Adaptive_Budgeting.md) · 260825 — same candidate-budget trade measured on the storage tier: 1,000 to 200 candidates keeps 90.5% of the top 10 at a third of the page reads
