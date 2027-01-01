# Episodic-Semantic Memory Architecture for Long-Horizon Scientific Agents

**Source** arXiv preprint · 2026-05-17 · [original](https://arxiv.org/abs/2605.17625) · Nikola Milosevic (Serbian Institute for Artificial Intelligence Research and Development, Novi Sad · Bayer A.G., Berlin)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper addresses the LLM context-window limitation that arises in long-horizon scientific collaboration agents. It proposes a **Dual Process Memory Architecture** that separates immediate episodic needs (a 10-message window) from long-term consolidated knowledge (growing at ~3 token/message). Evaluating 15,000 messages · 1,440 queries across 6 LLMs from OpenAI / Anthropic / Google, it sustained **70-85% accuracy at the 10,000-message mark** while consuming **62% fewer tokens** than full-context. Cross-model analysis showed complementary strengths — but at low absolute levels: on the per-query-type breakdown this architecture reaches **35.8% overall** against RAG's **25.8%**, winning decisively on *recent state* (75.0% vs 0.0%) and losing decisively on *historical retrieval* (30.0% vs 75.0%) and *long-term memory* (30.0% vs 80.0%). It also introduces the "Sim-to-Real gap" concept, identifying that real-world workflows exhibit linear memory growth and that consolidation quality is the principal constraint on scalability, and demonstrates that the system operates a profile containing 14,000+ scientific facts within 125k tokens.

## Progression
- **prev** [Multi-Layered Memory Architectures for LLM Agents: An Experimental Evaluation of Long-Term Context Retention](260331_Multi_Layered_Memory_Architectures_LLM_Agents.md) · 260331
- **prev** [Memanto: Typed Semantic Memory with Information-Theoretic Retrieval for Long-Horizon Agents](260423_Memanto_Typed_Semantic_Memory_Information_Theoretic_Retrieval_Long_Horizon_Agents.md) · 260423
- **prev** [MEMTIER: Tiered Memory Architecture and Retrieval Bottleneck Analysis for Long-Running Autonomous AI Agents](260505_MEMTIER_Tiered_Memory_Architecture_Retrieval_Bottleneck_Long_Running_Agents.md) · 260505
- **prev** [Storage Is Not Memory: A Retrieval-Centered Architecture for Agent Recall](260506_Storage_Is_Not_Memory_Retrieval_Centered_Architecture_For_Agent_Recall.md) · 260506
- **next** [Mem-π: Adaptive Memory through Learning When and What to Generate](260520_Paper_Mem_Pi_Adaptive_Memory_Learning_When_What_Generate.md) · 260520
- **next** [MemConflict: Evaluating Long-Term Memory Systems Under Memory Conflicts](260520_Paper_MemConflict_Evaluating_Long_Term_Memory_Systems_Memory_Conflicts.md) · 260520
- **next** [Memory-R2: Fair Credit Assignment for Long-Horizon Memory-Augmented LLM Agents](260520_Memory_R2_Fair_Credit_Assignment_Long_Horizon_Memory_Augmented_LLM_Agents.md) · 260520
