# KACE: Knowledge-Adaptive Context Engineering for Mathematical Reasoning

**Source** arXiv preprint · 2026-05-30 · [original](https://arxiv.org/abs/2606.00532) · Jayant Parashar, Suchendra M. Bhandarkar — **School of Computing, University of Georgia**
**Difficulty** L2 · **Verdict** CORE
---

## Abstract

KACE addresses a decisive limitation in the context engineering of large language models: "feedback accumulated in one growing prompt causes context bloat and limits the amount of learned guidance that can be used." That is, piling feedback and learned guidance accumulated across many runs into a single ever-growing prompt bloats the context and limits the amount of guidance that can actually be used. The paper splits that into two named costs: **context bloat** (irrelevant guidance crowds out useful information) and **an effective knowledge-store ceiling imposed by the active prompt size**. KACE separates **storing knowledge (storage, learning across runs)** from **using the information needed for a specific problem (usage, information for specific problems)** through an *epistemic and difficulty-based demarcation*, so the durable knowledge base can grow without forcing every problem to read the whole store.

Evaluated on three benchmarks, not one: **AIME 2025, MATH-HARD (L4–L5), and OlymMATH-EN (verifiable subset)**.

---

## Progression
- **see also** [PEEK: Context Map as an Orientation Cache for Long-Context LLM Agents](260520_Paper_PEEK_Context_Map_Orientation_Cache_Long_Context_LLM_Agents.md) · 260520 · [Tool-Schema Compression Enables Agentic RAG Under Constrained Context Budgets](260524_Paper_Tool_Schema_Compression_Enables_Agentic_RAG_Under_Constrained_Context_Budgets.md) · 260524
