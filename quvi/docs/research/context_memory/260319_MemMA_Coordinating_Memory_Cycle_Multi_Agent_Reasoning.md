# MemMA: Coordinating the Memory Cycle through Multi-Agent Reasoning and In-Situ Self-Evolution

**Source** arXiv · 2026-03-19 · [original](https://arxiv.org/abs/2603.18718) · Minhua Lin, Zhiwei Zhang, Hanqing Lu, Hui Liu, Xianfeng Tang, Qi He, Xiang Zhang, Suhang Wang (Pennsylvania State University, Amazon, Microsoft)
**Difficulty** L2 · **Verdict** CORE

## Abstract
Memory-augmented LLM agents maintain an external memory bank to support long-term interaction, but existing systems handle construction, retrieval, and utilization as independent subroutines. This causes strategic blindness on the forward path and sparse, delayed supervision on the backward path. MemMA is a plug-and-play multi-agent framework in which, on the forward path, a Meta-Thinker structurally guides the Memory Manager and the Query Reasoner, and on the backward path, in-situ self-evolving memory construction synthesizes probe QA pairs to convert memory failures into repair actions. On the LoCoMo benchmark it achieves consistent performance gains across diverse LLM backbones and storage backends.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012 — MemMA linkifies MemGPT as differentiation contrast (single-agent 2-tier vs 3-agent coordination)
- **prev** [E-mem: Multi-agent based Episodic Context Reconstruction](260129_E_Mem_Multi_Agent_Episodic_Context_Reconstruction.md) · 260129 — MemMA linkifies E-Mem as differentiation contrast (episodic preservation vs backward self-evolution)
- **prev** [MemSkill: Learning and Evolving Memory Skills for Self-Evolving Agents](260202_MemSkill_Learning_And_Evolving_Memory_Skills.md) · 260202 — MemMA linkifies MemSkill as differentiation contrast (learned skills vs training-free plug-and-play)
- **next** [ContextWeaver: Selective and Dependency-Structured Memory Construction for LLM Agents](260424_ContextWeaver_Selective_Dependency_Structured_Memory_LLM_Agents.md) · 260424
- **next** [Self-Evolving Multi-Agent Systems via Decentralized Memory](260522_Paper_Self_Evolving_Multi_Agent_Systems_Decentralized_Memory.md) · 260522
- **peer** [ConMem: Structured Memory-Guided Adaptation in Training-Free Multi-Agent Systems](260607_Paper_ConMem_Structured_Memory_Guided_Adaptation_Training_Free_Multi_Agent_Systems.md) · 260607
