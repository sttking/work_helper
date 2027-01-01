# MemCollab: Cross-Agent Memory Collaboration via Contrastive Trajectory Distillation

**Source** arXiv preprint · 2026-03-24 · [original](https://arxiv.org/abs/2603.23234) · Yurui Chang, Yiran Wu, Qingyun Wu, Lu Lin
**Difficulty** L3 · **Verdict** CORE

## Abstract

This work addresses the problem of memory sharing across heterogeneous LLM agents. Existing naive memory-transfer approaches actually degrade performance, because the stored knowledge is entangled with each agent's idiosyncratic reasoning patterns. MemCollab builds agent-agnostic memory by contrasting the trajectories of different agents solving the same task. Contrastive trajectory distillation extracts shareable task-level reasoning constraints and filters out model-specific artifacts. Task-aware retrieval activates only the relevant constraints at inference time. On MATH500, GSM8K, MBPP, and HumanEval, it achieves improvements in both accuracy and efficiency for mathematical reasoning and code generation.

## Progression
- **next** [Self-Evolving Multi-Agent Systems via Decentralized Memory](260522_Paper_Self_Evolving_Multi_Agent_Systems_Decentralized_Memory.md) · 260522
- **next** [DeferMem: Query-Time Evidence Distillation via Reinforcement Learning for Long-Term Memory QA](260522_Paper_DeferMem_Query_Time_Evidence_Distillation_RL_Long_Term_Memory_QA.md) · 260522
- **rival** [Multi-Agent Transactive Memory](260618_Paper_Multi_Agent_Transactive_Memory.md) · 260618 — raw trajectory vs contrastive distillation
- **see also** [When Does Memory Help Multi-Trajectory Inference for Tool-Use LLM Agents?](260527_When_Does_Memory_Help_Multi_Trajectory_Inference_Tool_Use_LLM_Agents.md) · 260527
