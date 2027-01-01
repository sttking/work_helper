# CALMem: Application-Layer Dual Memory for Conversational AI

**Source** arXiv 2605.20724 · 2026-05-20 · [original](https://arxiv.org/abs/2605.20724) · Rajendra Narayan Jena, Rajan Padmanabhan, Sankar Arumugam (all **Infosys Limited**)
**Difficulty** L2 · **Verdict** CORE

## Abstract
An LLM's fixed context window constrains conversational continuity. CALMem builds a dual memory (episodic + semantic) at the application layer without modifying the LLM itself, providing effectively unbounded effective context. **Episodic memory** indexes conversation history with sliding-window vector embeddings, and **semantic memory** stores agent-writable structured facts. **MOIM (Message of Injected Memory)** automatically retrieves·injects relevant past context every turn, **scaling injection depth *inversely* with context pressure** so that memory injection does not accelerate the compaction it is meant to mitigate. One of the key contributions is *intra-session retrieval* — even compacted turns remain searchable within the same session. The implementation is pure application layer (Rust), provider-agnostic, with zero overhead when disabled.

The paper also frames CALMem as **a cost architecture, not only a memory architecture**: retrieving ~750 tokens of relevant history per turn instead of carrying a multi-million-token window makes per-turn API cost "**one to two orders of magnitude lower**" than the naïve largest-window approach.

## Progression
- **prev** [Hierarchical Long-Term Semantic Memory for LinkedIn's Hiring Agent](260429_HLTM_Hierarchical_Long_Term_Semantic_Memory_LinkedIn_Hiring_Agent.md) · 260429
- **prev** [From Unstructured Recall to Schema-Grounded Memory: Reliable AI Memory via Iterative, Schema-Aware Extraction](260430_Schema_Grounded_Memory_Reliable_AI_Memory_via_Iterative_Schema_Aware_Extraction.md) · 260430
- **peer** [MemConflict: Evaluating Long-Term Memory Systems Under Memory Conflicts](260520_Paper_MemConflict_Evaluating_Long_Term_Memory_Systems_Memory_Conflicts.md) · 260520 · [Mem-π: Adaptive Memory through Learning When and What to Generate](260520_Paper_Mem_Pi_Adaptive_Memory_Learning_When_What_Generate.md) · 260520
