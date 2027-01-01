# Self-Compacting Language Model Agents

**Source** arXiv preprint · 2026-06-22 · [original](https://arxiv.org/abs/2606.23525) · Tianjian Li, Jingyu Zhang, William Jurayj, Xi Wang, Chuanyang Jin, Mehrdad Farajtabar, Eric Nalisnick, Daniel Khashabi — **Johns Hopkins University** and **Apple**
**Difficulty** L2 · **Verdict** CORE

## Abstract
An agent trace lengthened by chain-of-thought and tool calls accumulates stale content that anchors subsequent generation, and eventually exceeds the context window. Existing scaffolds respond with **fixed-interval compaction** keyed to a token threshold, but this trigger ignores trajectory structure and risks discarding partial results mid-derivation or mid-search. **SelfCompact** is a scaffold that lets *the model itself decide when and how to compact*, combining two inference-time elements — (i) a **compaction tool** that summarizes the accumulated context, and (ii) a **lightweight rubric** that specifies when to fire and when to suppress. Both are needed: given only the tool, open-weight models use it unevenly (calling at the wrong time or not at all), and the rubric alone cannot act. Used together, they elicit adaptive compaction without fine-tuning or external supervision. Across 6 benchmarks (competitive math · agentic search) and 7 models, SelfCompact matches or exceeds fixed-interval summarization at a fraction of the token cost, achieving up to **+18.1 points** over the no-summarization baseline in math and **+5–9 points** in agentic search at **30–70% lower per-question cost**.

**Three scope conditions the abstract's phrasing hides:**
- ⚠️ **The cost saving is an agentic-search result only.** The 30–70% figure is per-question cost against the *no-compaction* baseline on BrowseComp-Plus. On **competition math the comparison is deliberately budget-matched** — the authors "keep making the model compact until it uses a similar amount of tokens compared to SelfCompact for a fair comparison" — and SelfCompact actually spends slightly *more* than fixed-interval in every cell (48k vs 44k, 29k vs 26k, 93k vs 90k, 67k vs 64k).
- ⚠️ **The math baseline is context-capped, not budget-matched.** No-compaction is fixed at **[16k]** while SelfCompact runs at 48k–93k. So "+18.1 over no-summarization" compares a 93k-token run against a 16k-token one; the honest like-for-like math comparison is SelfCompact vs fixed-interval at matched budget, which is worth **+1.5 to +7.2** points.
- **All seven models are open-weight.** GPT-5.5, Claude Opus 4.7 and Gemini 3 Pro appear only in the Limitations section as models that "may detect context rot without a rubric." Nothing frontier is evaluated.

## Progression
- **prev** [Two Experiments on AI Agent Compaction](250830_Context_Engineering_Compaction.md) · 250830 — fixed-threshold compaction this self-determined approach supersedes
- **rival** [Recursive Language Models](251231_Recursive_Language_Models.md) · 251231 — lossless REPL recursion vs timed lossy compaction
- **peer** [ARC: Active and Reflection-driven Context Management for Long-Horizon Agents](260112_ARC_Active_Reflection_Driven_Context_Management.md) · 260112
