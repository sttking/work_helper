# TableCache: Primary Foreign Key Guided KV Cache Precomputation for Low Latency Text-to-SQL

**Source** arXiv · 2026-01-13 · [original](https://arxiv.org/abs/2601.08743) · Jinbo Su, Yuxuan Hu, Cuiping Li, Hong Chen, Jing Zhang (Renmin University of China, Key Laboratory of Data Engineering and Knowledge Engineering), Jia Li, Lintao Ma (Ant Group, Hangzhou)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In LLM-based Text-to-SQL systems, the process of re-encoding table schema and column information for every query is the primary bottleneck for **Time to First Token (TTFT)** latency. TableCache proposes a strategy that **precomputes table representations offline as KV caches** and loads them instantly during online inference. The key contribution is modeling primary-foreign key relationships as a graph and using **topological sort** to determine an encoding order that preserves cross-attention patterns between tables. The precomputed caches are organized in a **Table Trie** data structure for efficient retrieval, and cache-switching overhead is minimized through GPU cache management (LRU/FIFO/LFU policies) and query reranking. On the BIRD benchmark it achieves **up to a 3.62x TTFT speedup** while keeping the accuracy drop within 1%.

## Progression
- **prev** [Agentic NL2SQL to Reduce Computational Costs](251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md) · 251016
- **next** [Semantic Caching: Intent-Driven Context Engineering for NL2Code](260116_Semantic_Caching_Intent_Driven_Context_NL2Code.md) · 260116
- **next** [OptiSQL: Executable SQL Generation from Optical Tokens](260120_OptiSQL_Executable_SQL_From_Optical_Tokens.md) · 260120
- **peer** [MMQA: Evaluating LLMs with Multi-Table Multi-Hop Complex Questions](250424_Paper_MMQA_Evaluating_LLMs_With_Multi_Table_Multi_Hop_Complex_Questions.md) · 250424
