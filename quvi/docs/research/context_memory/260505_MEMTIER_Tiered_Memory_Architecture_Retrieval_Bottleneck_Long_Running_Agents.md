# MEMTIER: Tiered Memory Architecture and Retrieval Bottleneck Analysis for Long-Running Autonomous AI Agents

**Source** arXiv preprint · 2026-05-05 · [original](https://arxiv.org/abs/2605.03675) · Bronislav Sidik, Prof. Lior Rokach — **Institute for Applied AI Research, Ben-Gurion University of the Negev, Israel**
**Difficulty** L2 · **Verdict** CORE

## Abstract

A long-running autonomous agent's tool-execution success rate degrades sharply over time — this paper quantifies a 14 percentage point drop over a 72-hour window. It diagnoses the cause of this degradation as a retrieval bottleneck and proposes MEMTIER, a 3-tier memory architecture. **Episodic storage**, **weighted retrieval**, **semantic consolidation**, and **adaptive policy learning** are the core components. On LongMemEval-S, running Qwen2.5-7B on consumer hardware achieves 38.2% accuracy (+33pp over baseline), and with DeepSeek optimization, single-session recall reaches about 71%, surpassing the baseline. The entire system runs on a consumer laptop with a 6GB GPU.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [Contextual Agentic Memory is a Memo, Not True Memory](260430_Contextual_Agentic_Memory_is_Memo_Not_True_Memory.md) · 260430
- **next** [Episodic-Semantic Memory Architecture for Long-Horizon Scientific Agents](260517_Episodic_Semantic_Memory_Architecture_Long_Horizon_Scientific_Agents.md) · 260517
- **peer** [MemForest: An Efficient Agent Memory System with Hierarchical Temporal Indexing](260516_MemForest_Efficient_Agent_Memory_System_Hierarchical_Temporal_Indexing.md) · 260516 · [Memory Harnesses for Long-Running Research Agents — Stefania Druga, Sakana.ai](260812_Blog_Memory_Harnesses_For_Long_Running_Research_Agents_Stefania_Druga_Sakana.md) · 260812
- **see also** [Is Agent Memory a Database? Rethinking Data Foundations for Long-Term AI Agent Memory](260525_Is_Agent_Memory_A_Database_Rethinking_Data_Foundations_Long_Term_AI_Agent_Memory.md) · 260525
