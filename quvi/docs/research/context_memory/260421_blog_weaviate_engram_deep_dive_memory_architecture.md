# Engram: Memory by Weaviate

**Source** Weaviate · 2026-04-21 · [original](https://weaviate.io/blog/engram-deep-dive) · Dan Jones (Senior Machine Learning Engineer), Victoria Slocum (Machine Learning Engineer) — Weaviate. A 19-minute read.
**Difficulty** L2 · **Verdict** CORE

## Summary
- An engineering deep-dive into Engram, Weaviate's managed memory service: raw conversations and events run asynchronously through a Temporal-backed DAG that extracts, transforms and persists memories.
- The thesis is that memories must be actively maintained rather than piled up — long context degrades and re-bills every message, while raw conversation is noisy and contradictory.
- Three-tier scope isolation (project / user / property) and per-scope in-order queues are what make the store multi-tenant safe and deterministic under conflicting updates.

## Progression
In Weaviate's memory lineage, "Engram: Agent Memory System" disclosed an overview of the Engram product. This post is a deep-dive into that product's **engineering internals** down to the Temporal/DAG/scope-isolation level — a detailed implementation document of the same product line, expanding operational depth rather than making a new contribution along the progression. It is comparable as a production-grade implementation case of the agent interaction → reusable knowledge conversion proposed by PlugMem ([From Raw Interaction to Reusable Knowledge](260310_blog_microsoft_research_plugmem_rethinking_memory.md), Microsoft).

- **prev** [From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents](260310_blog_microsoft_research_plugmem_rethinking_memory.md) · 260310
- **next** [Contextual Agentic Memory is a Memo, Not True Memory](260430_Contextual_Agentic_Memory_is_Memo_Not_True_Memory.md) · 260430
- **disambiguation** [Less Context, More Accuracy: A Bi-Temporal Memory Engine for LLM Agents Where a Lean Retrieved Context Beats the Full History](260605_Paper_Less_Context_More_Accuracy_Bi_Temporal_Memory_Engine_For_LLM_Agents.md) · 260605 · [Memory and Continual Learning: Engram's Dan Biderman and Jessy Lin](260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin.md) · 260624
