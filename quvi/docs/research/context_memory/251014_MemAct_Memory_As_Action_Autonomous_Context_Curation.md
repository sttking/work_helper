# Memory as Action: Autonomous Context Curation for Long-Horizon Agentic Tasks

**Source** arXiv · 2025-10-14 · [original](https://arxiv.org/abs/2510.12635) · Yuxiang Zhang, Jiangming Shu, Ye Ma, Xueyuan Lin, Shangxi Wu, Jitao Sang
**Difficulty** L3 · **Verdict** CORE

## Abstract
This work proposes the MemAct framework, which defines working memory management in long-horizon agent tasks as a **learnable policy action**. **Whereas existing context management relies on heuristic-based compression or rule-based swapping, approaches that learn memory management via RL have been attempted in works such as [MemRL(260103)](260103_MemRL_Self_Evolving_Agents_Via_Runtime_RL.md), but research that defines memory management as a unified action space has been limited.** It formalizes context management as **in-place editing operations (deletion, insertion)** and trains it with reinforcement learning via Dynamic Context Policy Optimization. MemAct-RL-14B achieves **accuracy on par with a 16x larger model** while **reducing average context length by 51%**. The learned strategy generalizes across a range of task complexities.

## Progression
- **next** [MemRL: Self-Evolving Agents via Runtime RL on Episodic Memory](260103_MemRL_Self_Evolving_Agents_Via_Runtime_RL.md) · 260103
- **next** [ARC: Active and Reflection-driven Context Management for Long-Horizon Agents](260112_ARC_Active_Reflection_Driven_Context_Management.md) · 260112
- **next** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **next** [InfMem: Learning System-2 Memory Control for Long-Context Agent](260202_InfMem_Learning_System2_Memory_Control.md) · 260202
- **next** [MemSkill: Learning and Evolving Memory Skills for Self-Evolving Agents](260202_MemSkill_Learning_And_Evolving_Memory_Skills.md) · 260202
- **next** [MemReread: Enhancing Agentic Long-Context Reasoning via Memory-Guided Rereading](260511_MemReread_Memory_Guided_Rereading_Agentic_Long_Context_Reasoning.md) · 260511
- **next** [Less Context, More Accuracy: A Bi-Temporal Memory Engine for LLM Agents Where a Lean Retrieved Context Beats the Full History](260605_Paper_Less_Context_More_Accuracy_Bi_Temporal_Memory_Engine_For_LLM_Agents.md) · 260605
