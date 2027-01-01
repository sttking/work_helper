# DMF: A Deterministic Memory Framework for Conversational AI Agents

**Source** arXiv preprint · 2026-06-02 · [original](https://arxiv.org/abs/2606.03463) · Matteo Stabile, Enrico Zimuel (corresponding) — **Roma Tre University, Italy**
**Difficulty** L2 · **Verdict** CORE
---

## Abstract

Memory management in conversational AI systems commonly compresses past dialogue via LLM-based generative summarization. This approach creates three problems: (1) non-determinism, (2) increased cost from an LLM call at every compression, and (3) opacity. This paper proposes **DMF** (Deterministic Memory Framework). DMF removes LLM-based compression entirely and decides which interactions to preserve using only **classical NLP analysis + vector geometry + mathematical scoring**. As a result, it achieves accuracy equivalent to existing memory layers while **spending no tokens at all** on memory-context preparation.

---

## Progression
- **peer** [Cognis: Context-Aware Memory for Conversational AI Agents](260327_Cognis_Context_Aware_Memory_Conversational_AI_Agents.md) · 260327
- **see also** [LightThinker++: From Reasoning Compression to Memory Management](260404_LightThinkerPP_From_Reasoning_Compression_To_Memory_Management.md) · 260404
