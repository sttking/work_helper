# When Should Memory Stay Silent: Measuring Memory-Use Boundaries in Memory-Augmented Conversational Agents

**Source** arXiv preprint · 2026-06-05 · [original](https://arxiv.org/abs/2606.06055) · Lingxiang Xu, Jiaoyun Yang, Min Hu, Hongtu Chen, Ning An
**Difficulty** L2 · **Verdict** CORE
---

## Abstract

Long-term memory enables personalized interaction for LLM agents, but **when stored memory should be integrated into a response** remains unclear. This paper formalizes, as a measurement problem, the risk that arises when retrieved memory is injected unconditionally without asking whether it is *warranted in the current turn* — in particular, the phenomenon where **sensitive memory** leaks inappropriately into benign questions. The authors propose **RBI-Eval**: a probe-set-based controlled measurement framework that compares model behavior with and without access to sensitive memory under identical benign prompts. Evaluating 4 LLMs across a matched no-memory reference and 4 memory-access settings (full-context exposure + 3 retrieval systems), memory access sharply lowered the **Boundary Separation Score (BSS)** on its *sensitive-integration* dimension — **8.9%–26.6% for GPT-5.4-mini, but 51.1%–82.9% for Claude-Sonnet-4.6, DeepSeek-V4-Flash and Qwen3.5-9B** — and retrieval systems reduced exposure but did not eliminate integration *once sensitive memory reaches the generator*. **Control experiments on DeepSeek and GPT-5.4-mini establish that the effect is specific to sensitive content rather than a general consequence of personalization.** The conclusion is that safe personalization requires **memory-aware decisions on both the retrieval and the generation side**.

---

## Progression
- **prev** [Memanto: Typed Semantic Memory with Information-Theoretic Retrieval for Long-Horizon Agents](260423_Memanto_Typed_Semantic_Memory_Information_Theoretic_Retrieval_Long_Horizon_Agents.md) · 260423
- **peer** [Beyond Similarity: Trustworthy Memory Search for Personal AI Agents](260605_Paper_Beyond_Similarity_Trustworthy_Memory_Search_Personal_AI_Agents.md) · 260605 · [Learning When to Remember: Risk-Sensitive Contextual Bandits for Abstention-Aware Memory Retrieval in LLM-Based Coding Agents](260430_Learning_When_to_Remember_Risk_Sensitive_Bandits_Memory_Coding_Agents.md) · 260430 · [Memory Harnesses for Long-Running Research Agents — Stefania Druga, Sakana.ai](260812_Blog_Memory_Harnesses_For_Long_Running_Research_Agents_Stefania_Druga_Sakana.md) · 260812
- **see also** [Ask Only When Needed: Proactive Retrieval from Memory and Skills for Experience-Driven Lifelong Learning](260422_ProactAgent_Ask_Only_When_Needed_Proactive_Retrieval.md) · 260422
