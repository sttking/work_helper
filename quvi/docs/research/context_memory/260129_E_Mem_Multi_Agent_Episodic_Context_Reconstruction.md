# E-mem: Multi-agent based Episodic Context Reconstruction for LLM Agent Memory

**Source** arXiv · 2026-01-29 · [original](https://arxiv.org/abs/2601.21714) · Kaixiang Wang, Yidan Lin, Jiong Lou, Zhaojiacheng Zhou, Bunyod Suvonov, Jie Li (Shanghai Jiao Tong University)
**Difficulty** L2 · **Verdict** CORE

## Abstract
As LLM agents' advanced reasoning capabilities improve, memory systems are becoming increasingly important, yet existing approaches compress sequential information into fixed structures (embedding, graph) and thereby lose the contextual details essential for logical reasoning.
**Where [LSTM-MAS(260117)](260117_LSTM_MAS_Multi_Agent_Long_Context.md) compressed and relayed the long-context of a 4-agent chain via LSTM gates, this paper abandons compression itself and shifts to episodic context reconstruction, in which multiple assistants maintain and reason over uncompressed memory segments — achieving LoCoMo F1 54%+ (SOTA GAM +7.75%) with 70%+ token cost savings.**
E-mem shifts the paradigm from memory preprocessing to **episodic context reconstruction**. Multiple assistant agents maintain uncompressed memory segments, a master agent forms a plan, and the assistants actively reason within their memory segments to extract relevant evidence. On the LoCoMo benchmark it achieves an F1 above 54%, surpassing the prior SOTA GAM by 7.75% while reducing token cost by over 70%.

## Progression
- **prev** [LSTM-MAS: A Long Short-Term Memory Inspired Multi-Agent System for Long-Context Understanding](260117_LSTM_MAS_Multi_Agent_Long_Context.md) · 260117
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [ARC: Active and Reflection-driven Context Management for Long-Horizon Agents](260112_ARC_Active_Reflection_Driven_Context_Management.md) · 260112 — E-mem diff-table names ARC (reflection compression) as prior; reconstruction-without-compression contrast
- **next** [Field-Theoretic Memory for AI Agents: Continuous Dynamics for Context Preservation](260131_Field_Theoretic_Memory_For_AI_Agents.md) · 260131
- **next** [MemMA: Coordinating the Memory Cycle through Multi-Agent Reasoning and In-Situ Self-Evolution](260319_MemMA_Coordinating_Memory_Cycle_Multi_Agent_Reasoning.md) · 260319 — MemMA linkifies E-Mem as differentiation contrast (episodic preservation vs backward self-evolution)
- **see also** [MemSkill: Learning and Evolving Memory Skills for Self-Evolving Agents](260202_MemSkill_Learning_And_Evolving_Memory_Skills.md) · 260202
