# Improving Agents is a Data Mining Problem

**Source** LangChain · 2026-07-07 · [original](https://www.langchain.com/blog/improving-agents-is-a-data-mining-problem) · Vivek Trivedy (LangChain)
**Difficulty** L2 · **Verdict** KEEP
- **Talk**: https://www.youtube.com/watch?v=CvRngaQZQ3Y (AI Engineer, published 2026-08-12)
- **Source note**: a write-up of the author's **AI Engineer World's Fair 2026** talk — a walkthrough of the slides with added commentary and "(semi-)spicy takes", which is why it reads as synthesis rather than a new mechanism, repackaging LangChain's continual-improvement thesis around a data-mining metaphor. **The talk recording was published later (2026-08-12) and is the primary artifact**; it is not catalogued separately, since post and talk are the same content by the same author. Points marked *(talk only)* below are drawn from the talk's transcript and cover material the post does not contain.

## Summary
- Improving an agent is a data-mining problem: continual learning, harness engineering and post-training all reduce to curating trace data at scale to run experiments.
- The recommended sequence is a sandwich — harness engineering first for its fast feedback, fine-tuning at the intelligence ceiling or when volume justifies distillation, then harness again.
- Traces beat scores as the improvement signal, evals function as the training data, and mining them cheaply is the argument for a fine-tuned small open model as the judge.

## Progression
This is a LangChain thesis-series installment. Its "observe → mine → improve" loop restates [「Continual learning for AI agents」](../context_memory/260405_blog_langchain_continual_learning_ai_agents.md), and its trace-mining engine is the conceptual layer above 「Introducing LangSmith Engine」 (which productizes automated trace clustering → diagnosis → PR). The headline **13.7% lift on Terminal Bench 2.0 through harness engineering alone** is re-imported from an earlier LangChain post. The harness-as-knowledge-transfer-surface framing continues [「Your harness, your memory」](../context_memory/260411_blog_langchain_your_harness_your_memory.md). The only genuinely fresh morsel is the trace-judge economics point (below), which is a refinement rather than a thesis-level delta.

- **prev** [Continual learning for AI agents](../context_memory/260405_blog_langchain_continual_learning_ai_agents.md) · 260405 — repackages the continual-improvement observe→mine→improve thesis with no claim-level delta
- **next** [Better tools made Copilot code review worse. Here's how we actually improved it.](260710_Blog_Better_Tools_Made_Copilot_Code_Review_Worse.md) · 260710 — harness-first funnel driven by traces/benchmarks; this supplies the empirical regression case
- **peer** [Your harness, your memory](../context_memory/260411_blog_langchain_your_harness_your_memory.md) · 260411
- **see also** [Lessons from Studying Every Memory System — Shlok Khemani, Independent](../context_memory/260812_Blog_Lessons_From_Studying_Every_Memory_System_Shlok_Khemani.md) · 260812
