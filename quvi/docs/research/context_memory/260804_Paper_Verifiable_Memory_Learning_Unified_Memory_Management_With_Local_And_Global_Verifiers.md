# Verifiable Memory: Learning Unified Memory Management with Local and Global Verifiers for Large Language Model Agents

**Source** arXiv preprint · 2026-08-04 · [original](https://arxiv.org/abs/2608.03137) · Xiaolong Sun, Qichao Wang, Hangyu Li, Liang Chen (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** KEEP
- **Source access**: arXiv abstract page only; the verifier architectures, the RL curriculum stages, and the per-benchmark tables are unverified.

## Abstract

"Existing methods commonly optimize long-term memory and short-term memory separately, while unified policies are often trained primarily with trajectory-level feedback, which provides weak credit for individual memory decisions." **VerMem** treats **long-term memory (LTM)**, **active context**, and **episodic history** as three distinct states managed by one policy over **seven atomic operations** — add / revise / delete LTM entries, retrieve, filter, summarize context, and restore episodic fragments. Training combines SFT with a **three-stage RL curriculum** under hierarchical credit assignment that mixes task signal, evidence-recall, efficiency, and constraint violations. The novel component is a verifier pair used **at training time only**: a **local verifier** scores each executable memory transition, and a **global verifier** assesses evidence coherence and terminal-memory consistency after the task. Across five benchmarks and two LLM backbones it reports wins on "the vast majority of reported metrics" and "the strongest efficiency–performance frontier" on interactive benchmarks under token budgets.

## Progression
- **prev** [Mem-π: Adaptive Memory through Learning When and What to Generate](260520_Paper_Mem_Pi_Adaptive_Memory_Learning_When_What_Generate.md) · 260520 — same learned-memory-policy line; verifier-based per-decision credit replaces Mem-pi's learned when/what generation policy
- **peer** [Memory-R2: Fair Credit Assignment for Long-Horizon Memory-Augmented LLM Agents](260520_Memory_R2_Fair_Credit_Assignment_Long_Horizon_Memory_Augmented_LLM_Agents.md) · 260520 · [Memory as a Controlled Process: Learned Adaptive Memory Management for LLM Agents](260715_Paper_Memory_As_A_Controlled_Process_Learned_Adaptive_Memory_Management_For_LLM_Agents.md) · 260715 · [Toward Reliable Context Compression for Long-Horizon Agents: An Empirical Study of Execution Instability](260806_Paper_Toward_Reliable_Context_Compression_For_Long_Horizon_Agents_An_Empirical_Study_Of_Execution_Instability.md) · 260806
