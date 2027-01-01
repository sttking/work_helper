# Semantic Caching and Intent-Driven Context Optimization for Multi-Agent Natural Language to Code Systems

**Source** arXiv · 2026-01-16 · [original](https://arxiv.org/abs/2601.11687) · Harmohit Singh
**Difficulty** L2 · **Verdict** CORE

## Abstract
Presents a cost/latency optimization architecture for production multi-agent NL2Code systems. Three core innovations: (1) a semantic caching system combining LLM-based equivalence detection with structured adaptation hints, achieving a 67% cache hit rate on production queries, (2) a dual-threshold decision mechanism separating exact-match retrieval from reference-guided generation, (3) intent-driven dynamic prompt assembly with table-aware context filtering that cuts token consumption by 40-60%. Deployed for enterprise inventory management, it processes 10,000+ queries at an 8.2s average latency and 94.3% semantic accuracy.

## Progression
Where [TableCache (260113)](260113_TableCache_PK_FK_Guided_KV_Cache.md) shortened Text-to-SQL TTFT by 3.62× via PK-FK-relationship-based KV-cache pre-computation, this paper simultaneously reduces NL2Code cost and latency with a caching system that judges query equivalence at the semantic level — complementary in that it caches at the level of query meaning rather than at the KV-cache level.

- **prev** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825
- **prev** [TableCache: Primary Foreign Key Guided KV Cache Precomputation for Low Latency Text-to-SQL](260113_TableCache_PK_FK_Guided_KV_Cache.md) · 260113
- **prev** [Agentic NL2SQL to Reduce Computational Costs](251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md) · 251016
- **next** [OptiSQL: Executable SQL Generation from Optical Tokens](260120_OptiSQL_Executable_SQL_From_Optical_Tokens.md) · 260120
