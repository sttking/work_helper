# Stateful Reasoning via Insight Replay

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.14457) · Bin Lei, Caiwen Ding, Jiachen Yang, Ang Li, Xin Eric Wang
**Difficulty** L2 · **Verdict** CORE

## Abstract

Chain-of-Thought (CoT) reasoning has become the foundation of multi-step reasoning, but on a *given* problem accuracy follows an **inverted U** in chain length — it rises to a peak, then declines (harder problems shift the peak rightward). This paper diagnoses one major cause as **attention to the critical insights generated early in the CoT weakening as the chain grows longer**, and proposes **InsightReplay** — the model periodically extracts critical insights from its own reasoning trace and **replays** them near the active generation frontier, preserving accessibility as reasoning scales.

The evidence is a **2 × 3 × 4 grid** — two scales × three families ({Qwen3.5, Gemma-4, R1-Distill-Qwen}) × four benchmarks ({AIME, HMMT, GPQA Diamond, LiveCodeBench v5}) = **24 settings, all of which 3-round InsightReplay improves**, for a **macro-averaged +1.65 points** (micro +1.21) over standard CoT and a largest single cell of **+9.2 points** on R1-Distill-32B / LCB. Beyond the empirical grid the paper contributes (a) two measured *properties* of critical insights, (b) **two theorems** proving InsightReplay shifts the optimal CoT length rightward and raises peak accuracy, (c) an **agentic SWE-Bench-Verified evaluation**, and (d) a **post-training GRPO** result where the InsightReplay rollout protocol prevents late-training collapse.

## Progression
- **prev** [Learning When to Attend: Conditional Memory Access for Long-Context LLMs](260318_Learning_When_To_Attend_Conditional_Memory_Access.md) · 260318
- **prev** [Decocted Experience Improves Test-Time Inference in LLM Agents](260406_Decocted_Experience_Improves_Test_Time_Inference_LLM_Agents.md) · 260406
