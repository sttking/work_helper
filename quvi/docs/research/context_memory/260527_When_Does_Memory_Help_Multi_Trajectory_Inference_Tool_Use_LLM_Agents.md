# When Does Memory Help Multi-Trajectory Inference for Tool-Use LLM Agents?

**Source** arXiv preprint · 2026-05-27 · [original](https://arxiv.org/abs/2605.28224) · Xinzhe Li, Yaguang Tao (RMIT University)
**Difficulty** L3 · **Verdict** CORE

## Abstract
The authors investigate how memory mechanisms help multi-trajectory inference for tool-using LLM agents. They propose a framework that classifies memory along two dimensions — scope of transfer (within a single expansion vs. across trajectories) and the abstraction of the transferred content. Testing four memory methods across three inference strategies (best-of-N, beam search, MCTS) on four tool-use benchmarks, they find that the same memory method yields statistically distinguishable results depending on the inference strategy, even on the same example. Key findings: reflection succeeds only when combined with MCTS, within-expansion injection helps the diversity-constrained beam search, and atomic fact extraction shortens trajectory length by 19-26% on structured tasks while preserving accuracy.

## Progression
- **next** [Memory Harnesses for Long-Running Research Agents — Stefania Druga, Sakana.ai](260812_Blog_Memory_Harnesses_For_Long_Running_Research_Agents_Stefania_Druga_Sakana.md) · 260812 — Posed the boundary question this answers with a clean negative: when the corpus fits in context, the harness is pure cost
- **peer** [MemFactory: Unified Inference & Training Framework for Agent Memory](260331_MemFactory_Unified_Inference_Training_Framework_Agent_Memory.md) · 260331
- **see also** [MemCollab: Cross-Agent Memory Collaboration via Contrastive Trajectory Distillation](260324_MemCollab_Cross_Agent_Memory_Collaboration_Contrastive_Trajectory_Distillation.md) · 260324 · [Inference-Time Budget Control for LLM Search Agents](../agent_engineering/260507_Paper_Inference_Time_Budget_Control_LLM_Search_Agents.md) · 260507 · [ConMem: Structured Memory-Guided Adaptation in Training-Free Multi-Agent Systems](260607_Paper_ConMem_Structured_Memory_Guided_Adaptation_Training_Free_Multi_Agent_Systems.md) · 260607 · [Multi-Agent Transactive Memory](260618_Paper_Multi_Agent_Transactive_Memory.md) · 260618
