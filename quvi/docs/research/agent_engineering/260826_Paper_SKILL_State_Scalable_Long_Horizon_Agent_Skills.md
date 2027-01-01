# SKILL.state: Scalable Long-Horizon Agent Skills

**Source** EMNLP 2026 · 2026-08-26 · [original](https://arxiv.org/abs/2608.26263) · Sanket Badhe, Priyanka Tiwari, Jonghyun Chung (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The abstract states the architecture, the per-step context contract and the direction of the results (accuracy up, cumulative tokens down). **No benchmark names, no absolute numbers and no ablation are visible in the source** — the results below are therefore reported as directions, which is the caveat the daily triage attached to its rigor read.

## Abstract

LLMs increasingly act as autonomous agents executing complex, long-running **procedural skills**. Existing agent runtimes maintain execution by **continually appending** observations, actions and intermediate reasoning traces to an ever-growing conversation history, causing **latency degradation and context-poisoning failures** over long horizons. **SKILL.state** is a runtime architecture that replaces append-only conversational history with an **explicit, mutable execution state**. At each step the model receives **only three things: the immutable skill specification, the current structured execution state, and the latest observation**. Intermediate reasoning is **discarded immediately after producing a validated state update**, so the prompt does not grow with execution history. Across diverse datasets, models and execution environments, SKILL.state **improves task accuracy while substantially reducing cumulative token consumption**. The authors present explicit execution state as an **effective and architecture-agnostic abstraction** for scalable long-horizon agent skills.

## Progression
- **peer** [The Compaction Cliff in Long-Running AI Agent Memory](../context_memory/260824_Paper_The_Compaction_Cliff_In_Long_Running_AI_Agent_Memory.md) · 260824
