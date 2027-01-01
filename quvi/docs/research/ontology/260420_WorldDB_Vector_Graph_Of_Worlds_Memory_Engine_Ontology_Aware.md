# WorldDB: A Vector Graph-of-Worlds Memory Engine with Ontology-Aware Write-Time Reconciliation

**Source** arXiv · 2026-04-20 · [original](https://arxiv.org/abs/2604.18478) · Harish Santhanalakshmi Ganesan — **Independent Researcher** (single author)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**Following Memori (2026-03), which structured data via semantic triples, and Multi-Layered Memory Architectures (2026-03), which approached the agent-memory problem through hierarchical memory design, this paper presents WorldDB, a persistent memory engine that combines an ontology-aware graph structure with write-time reconciliation.**

To address the persistent-memory limitations of stateless chatbots, the paper proposes a memory engine that combines a recursive node structure with an embedded ontology, builds a Merkle-style audit trail out of content-addressed immutable nodes, and manages supersession and contradiction via a write-time edge handler. On the LongMemEval-s benchmark it achieves **96.40% overall / 97.11% task-averaged accuracy**, substantially exceeding prior systems.

## Progression
- **prev** [Memori: A Persistent Memory Layer for Efficient, Context-Aware LLM Agents](../context_memory/260320_Memori_Persistent_Memory_Layer_Efficient_Context_Aware_LLM_Agents.md) · 260320
- **prev** [ByteRover: Agent-Native Memory Through LLM-Curated Hierarchical Context](../context_memory/260402_ByteRover_Agent_Native_Memory_LLM_Curated_Hierarchical_Context.md) · 260402
- **next** [Quipu: A Governed Bitemporal Knowledge Graph Store](260817_Paper_Quipu_A_Governed_Bitemporal_Knowledge_Graph_Store.md) · 260817 — bitemporality extended from data to trust labels, verdicts and the governance rules themselves
