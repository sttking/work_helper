# Universal LLM Memory Does Not Exist

**Source** Fastpaca · 2025-11-21 · [original](https://fastpaca.com/blog/memory-isnt-one-thing) · Sebastian Lund (Fastpaca)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Universal LLM memory does not exist: semantic memory (for the user) and working memory (for the agent) have opposite requirements and are being solved with one tool.
- On MemBench a plain long-context baseline beat the dedicated systems — 84.6% vs Mem0 49.3% and Zep 51.6% — while running 20–29× faster and 12.5–77× cheaper.
- The failure happens at write time: LLM-on-write extraction corrupts data before storage, and no retrieval optimization can repair a database of hallucinations.

## Progression
This post is both the "universality-is-impossible" conclusion of the LLM-2 progression and the origin of the CE-7 progression. In LLM-2, [「Generative Agents」](230401_generative_agents.md) established a single-memory architecture via the Memory Stream (Recency/Importance/Relevance) — one memory type serving every need; this post splits that into **semantic (for the user) vs working (for the agent)** and argues the required properties are opposite: fuzzy, extracted and graph-based on one side, lossless, temporal and exact on the other. It runs concurrently with [「Evo-Memory: Benchmarking LLM Agent Test-Time Learning with Self-Evolving Memory」](251125_evo_memory.md), which four days later evaluates the test-time learning ability of self-evolving memory with the ReMem benchmark — a contemporary rather than an antecedent, and a complementary axis: where Evo-Memory measures whether memory *improves* over a task stream, this post measures whether a dedicated memory system beats not having one at all. Its answer, via MemBench, is that a simple long-context baseline (84.6%) is more accurate than dedicated memory systems (Mem0 49.3%, Zep 51.6%) while being 12.5–77× cheaper **and 20–29× faster**. Evo-Memory did not pin down the structural limitation this post names — the encoding-time hallucination of the LLM-on-write architecture.

- **prev** [Generative Agents: Interactive Simulacra of Human Behavior](230401_generative_agents.md) · 230401
- **next** [Evo-Memory: Benchmarking LLM Agent Test-Time Learning with Self-Evolving Memory](251125_evo_memory.md) · 251125
- **next** [The Limit in the Loop](260204_Limit_In_The_Loop.md) · 260204
- **next** [From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents](260310_blog_microsoft_research_plugmem_rethinking_memory.md) · 260310
- **rival** [Zep: A Temporal Knowledge Graph Architecture for Agent Memory](250120_Paper_Zep_Temporal_Knowledge_Graph_Architecture_Agent_Memory.md) · 250120 — MemBench re-measurement: Zep 51.6% / ~$152.60 vs plain long-context 84.6% / $1.98; names Zep's LLM-on-Write recursive graph update as the Fact Extraction Fallacy
- **empirical_backup** [Don't Ask the LLM to Track Freshness: A Deterministic Recipe for Memory Conflict Resolution](260531_Paper_Deterministic_Recipe_For_Memory_Conflict_Resolution.md) · 260531
