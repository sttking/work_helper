# Enhancing Software Engineering Through Closed-Loop Memory Optimization

**Source** arXiv preprint · 2026-06-04 · [original](https://arxiv.org/abs/2606.05646) · Xuehang Guo, Zora Zhiruo Wang, Qingyun Wang, Graham Neubig, Xingyao Wang
**Difficulty** L2 · **Verdict** KEEP

## Abstract

LLM-based software-engineering agents repeat the same mistakes every time they solve a task and fail to reuse experience gained in the past on the next task. Existing memory-augmented agents lack a **principled utility evaluation** that decides what to keep in memory, so even unhelpful or outright harmful memories accumulate. This paper proposes a **closed-loop memory optimization** framework that defines memory utility as **downstream impact validation**. That is, it verifies whether a given memory item actually raises task success rate and efficiency, and preserves/reinforces only the verified ones. It works in both the single-episode (accumulating within one task) and cross-episode (transfer across tasks) scenarios, and uses a task-agnostic evaluation benchmark and annotation-free optimization signals. As a result, it raises success rate by up to 5.25% and resolve efficiency by 4.63% while reducing computational cost by at least 9.79%.

## Progression
- **peer** [MemRL: Self-Evolving Agents via Runtime RL on Episodic Memory](260103_MemRL_Self_Evolving_Agents_Via_Runtime_RL.md) · 260103 · [When Continual Learning Moves to Memory: A Study of Experience Reuse in LLM Agents](260429_When_Continual_Learning_Moves_To_Memory.md) · 260429
- **see also** [Memex(RL): Scaling Long-Horizon LLM Agents via Indexed Experience Memory](260304_Memex_RL_Scaling_Long_Horizon_LLM_Agents_Indexed_Experience_Memory.md) · 260304
