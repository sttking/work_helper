# Learning to Retrieve: Dual-Level Long-Term Memory for Text-to-SQL Agents

**Source** arXiv preprint · 2026-05-30 · [original](https://arxiv.org/abs/2606.00547) · Yibo Wang, Nikki Lijing Kuang, Philip S. Yu, Zhewei Yao, Yuxiong He
**Difficulty** L3 · **Verdict** CORE

## Abstract

This work addresses the memory retrieval problem of interactive Text-to-SQL agents that perform multi-turn database interaction. Existing approaches split into two branches: the **static approach** uses a fixed similarity metric and is therefore not optimized for "utility," while the **dynamic approach** learns from sparse supervision and retrieves at only a single horizon. The authors propose **MERIT** — it maintains both episode-level memory (global strategic guidance) and turn-level memory (local decision support) at the same time, and uses a reinforcement-learned retrieval policy at both levels. The sparse intermediate supervision problem is solved with a Process Reward Model that supplies dense proxy reward to turn-level selection. On BIRD-Interact it outperforms the no-memory, static, and dynamic baselines while also reducing the average number of interaction turns.

## Progression
- **peer** [Memory Architectures for Multi-Turn Text-to-SQL: A Benchmark and Empirical Study](260525_Memory_Architectures_For_Multi_Turn_Text_To_SQL_Benchmark_Empirical_Study.md) · 260525 · [MTSQL-R1: Towards Long-Horizon Multi-Turn Text-to-SQL via Agentic Training](251012_MTSQL_R1_Multi_Turn_Text_to_SQL_Via_Agentic_Training.md) · 251012
