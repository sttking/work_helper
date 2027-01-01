# MemConflict: Evaluating Long-Term Memory Systems Under Memory Conflicts

**Source** arXiv 2605.20926 · 2026-05-20 · [original](https://arxiv.org/abs/2605.20926) · Zhen Tao, Jinxiang Zhao, Peng Liu, Wei Xu (**Renmin University of China**) · Dinghao Xi (**Shanghai University of Finance and Economics**) · Yanfang Chen, Zhiyu Li — code and dataset at `github.com/TaoZhen1110/MemConflict`
**Difficulty** L2 · **Verdict** CORE

## Abstract
MemConflict is a diagnostic framework that evaluates how conversational AI's long-term memory systems handle mutually conflicting information across multi-session settings. It defines memory validity as a *query-conditioned fitness-for-use problem* and formalizes three kinds of conflict — **dynamic / static / conditional**. The benchmark is built from structured user profiles and multi-session dialogues with deliberately inserted conflicts and semantic distractors. Evaluating six systems showed that **answer accuracy often diverges from memory retrieval/ranking**, and performance degrades as history length, distractors, **implicit queries**, and conflict distance increase. The core failure modes are the absence of supporting memory and the invalid use of retrieved memory.

**The three conflicts map onto three distinct validity dimensions**, which the abstract states explicitly: dynamic → **temporal validity**, static → **factual correctness**, conditional → **contextual applicability**.

⚠️ **Scale — the benchmark is small.** **12 instances** (one per virtual user), each averaging **52.33 sessions / 2,349 dialogue turns / 203,911 tokens** and **124.33 queries**. The query mix is deliberately skewed (dynamic 90.82, static 16.65, conditional 16.86 per instance), so aggregates are reported as **macro-averages over conflict types** "so that aggregate scores are not dominated by the more frequent dynamic conflicts." Across the whole benchmark, static and conditional conflicts amount to roughly 200 questions each.

⚠️ **Everything runs on one model**: "All LLM calls used in benchmark construction, including profile generation, dialogue generation, query generation, **and memory-system backends that require an LLM**, use `gpt-5.0-mini`." Answer and memory-item judgments are **LLM-assisted then human-verified**.

## Progression
- **prev** [Episodic-Semantic Memory Architecture for Long-Horizon Scientific Agents](260517_Episodic_Semantic_Memory_Architecture_Long_Horizon_Scientific_Agents.md) · 260517
