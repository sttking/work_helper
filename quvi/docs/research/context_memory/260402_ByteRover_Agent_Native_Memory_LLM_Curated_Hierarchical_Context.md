# ByteRover: Agent-Native Memory Through LLM-Curated Hierarchical Context

**Source** arXiv · 2026-04-02 · [original](https://arxiv.org/abs/2604.01599) · Andy Nguyen, Danh Doan, Hoang Pham, Bao Ha, Dat Pham, Linh Nguyen, Hieu Nguyen, Thien Nguyen, Cuong Do, Phat Nguyen, Toan Nguyen (all ByteRover, byterover.dev)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**From the line of work that treated an agent's external memory as hand-crafted RAG, this paper packages LLM-curated hierarchical context as an agent-native memory primitive, standardizing the memory interface of production agents.**

It proposes an agent-native memory approach in which **the same LLM that reasons also curates, structures, and retrieves knowledge**. It uses a **hierarchical Context Tree** that stores information as markdown files, without vector DBs, graph DBs, or embedding services. It achieves state-of-the-art accuracy on LoCoMo and competitive results on LongMemEval.

## Progression
- **next** [Contextual Agentic Memory is a Memo, Not True Memory](260430_Contextual_Agentic_Memory_is_Memo_Not_True_Memory.md) · 260430
- **next** [WorldDB: A Vector Graph-of-Worlds Memory Engine with Ontology-Aware Write-Time Reconciliation](../ontology/260420_WorldDB_Vector_Graph_Of_Worlds_Memory_Engine_Ontology_Aware.md) · 260420
- **peer** [MemForest: An Efficient Agent Memory System with Hierarchical Temporal Indexing](260516_MemForest_Efficient_Agent_Memory_System_Hierarchical_Temporal_Indexing.md) · 260516
