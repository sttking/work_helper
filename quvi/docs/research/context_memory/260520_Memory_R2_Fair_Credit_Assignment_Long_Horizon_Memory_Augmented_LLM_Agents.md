# Memory-R2: Fair Credit Assignment for Long-Horizon Memory-Augmented LLM Agents

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.21768) · Sikuan Yan\*, Ahmed Bahloul\*, Ercong Nie, Susanna Schwarzmann, Riccardo Trivisonno, Volker Tresp, Yunpu Ma† — **LMU Munich** / Munich Center for Machine Learning / **Huawei Heisenberg Research Center (Munich)** / TU Munich. \*equal contribution, †corresponding. **Code released.**
**Difficulty** L3 · **Verdict** CORE

## Abstract

Memory-augmented LLM agents enable multi-session interaction beyond the finite context window, but training them with reinforcement learning raises a fundamental credit assignment problem. The key observation is that **"memory turns the agent's past actions into part of the future environment"** — because different rollouts maintain different memory states, comparing trajectories becomes unfair. Even when two rollouts produce the same answer, one may have reached it thanks to a good memory write while the other arrived by a lucky guess, yet the end-to-end reward cannot distinguish the two. The authors propose **LoGo-GRPO**, which combines local rerollout (comparing only the outcomes of memory operations from the same intermediate state) with global end-to-end training to assign fair credit to memory operations. Stability is secured through co-learning, in which a shared LLM backbone instantiates both the fact extractor and the memory manager via role-specific prompting, and through a progressive curriculum that gradually grows the training horizon from 8 → 16 → 32 sessions.

## Progression
- **prev** [Oblivion: Self-Adaptive Agentic Memory Control through Decay-Driven Activation](260331_Oblivion_Self_Adaptive_Agentic_Memory_Control_Decay_Driven_Activation.md) · 260331
- **prev** [Episodic-Semantic Memory Architecture for Long-Horizon Scientific Agents](260517_Episodic_Semantic_Memory_Architecture_Long_Horizon_Scientific_Agents.md) · 260517
- **peer** [Mechanistic Attention Guidance for Agent Memory Refinement](260720_Paper_Mechanistic_Attention_Guidance_For_Agent_Memory_Refinement.md) · 260720 · [From Memory to Skills: Evidence-Grounded Co-Evolution Governance for Long-Horizon LLM Agents](260718_Paper_From_Memory_To_Skills_Evidence_Grounded_Co_Evolution_Governance_Long_Horizon_LLM_Agents.md) · 260718 · [Verifiable Memory: Learning Unified Memory Management with Local and Global Verifiers for Large Language Model Agents](260804_Paper_Verifiable_Memory_Learning_Unified_Memory_Management_With_Local_And_Global_Verifiers.md) · 260804
