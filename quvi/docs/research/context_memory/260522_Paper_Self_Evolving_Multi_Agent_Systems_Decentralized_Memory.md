# Self-Evolving Multi-Agent Systems via Decentralized Memory

**Source** arXiv preprint · 2026-05-22 · [original](https://arxiv.org/abs/2605.22721) · Guangya Hao, Yunbo Long, Zhuokai Zhao (affiliations not specified on arXiv page)
**Difficulty** L4 · **Verdict** CORE

## Abstract
Self-evolving multi-agent systems are a promising path toward LLM agents that continually improve from experience, and at their foundation lies persistent memory.
**Where 「S-Bus(260519)」 coordinated the read set of a central shared state server-side, this paper dismantles the shared repository itself, proposing decentralized memory in which each agent holds dual-pool (exploitation·exploration) memory reweighted online via LLM-judge feedback — proving global reachability·O(log T) regret, **up to** +23.8% over the centralized baseline / **up to** +52.5% over no-memory, with up to 49%↓ tokens.**
However, almost all existing designs adopt a centralized repository shared across agents, incurring communication·coordination overhead, privacy issues, and the collapse of agent diversity. This paper proposes a decentralized memory framework called DecentMem — each agent holds its own dual-pool memory (an exploitation pool consolidating past trajectories, and an exploration pool of LLM-generated candidates for unencountered contexts), and the two pools are reweighted online via the stage-wise feedback of an LLM-as-a-judge. Theoretically, it proves that this design guarantees global reachability of the solution space and achieves O(log T) cumulative regret within a constant factor of the stochastic bandit lower bound. Across 3 frameworks (AutoGen·DyLAN·AgentNet), 5 backbones (Qwen3 4B/8B/14B and Gemma4 E2B/E4B), and 5 benchmarks (math·code·QA·embodied), DecentMem improves average accuracy **by up to** 23.8% over the strongest centralized memory baseline and **by up to** 52.5% over the no-memory baseline, while reducing token usage by up to 49%. (The 5 backbones are three Qwen3 — 4B/8B/14B — plus two Gemma4 — E2B/E4B.)

## Progression
- **prev** [Evo-Memory: Benchmarking LLM Agent Test-Time Learning with Self-Evolving Memory](251125_evo_memory.md) · 251125
- **prev** [AOI: Context-Aware Multi-Agent Operations via Dynamic Scheduling and Hierarchical Memory Compression](251215_AOI_Context_Aware_Multi_Agent_Operations.md) · 251215
- **prev** [MemRL: Self-Evolving Agents via Runtime RL on Episodic Memory](260103_MemRL_Self_Evolving_Agents_Via_Runtime_RL.md) · 260103
- **prev** [LSTM-MAS: A Long Short-Term Memory Inspired Multi-Agent System for Long-Context Understanding](260117_LSTM_MAS_Multi_Agent_Long_Context.md) · 260117
- **prev** [MemMA: Coordinating the Memory Cycle through Multi-Agent Reasoning and In-Situ Self-Evolution](260319_MemMA_Coordinating_Memory_Cycle_Multi_Agent_Reasoning.md) · 260319
- **prev** [MemCollab: Cross-Agent Memory Collaboration via Contrastive Trajectory Distillation](260324_MemCollab_Cross_Agent_Memory_Collaboration_Contrastive_Trajectory_Distillation.md) · 260324
- **peer** [ConMem: Structured Memory-Guided Adaptation in Training-Free Multi-Agent Systems](260607_Paper_ConMem_Structured_Memory_Guided_Adaptation_Training_Free_Multi_Agent_Systems.md) · 260607 · 「Skill-MAS: Evolving Meta-Skill for Automatic Multi-Agent Systems」 · 260617
