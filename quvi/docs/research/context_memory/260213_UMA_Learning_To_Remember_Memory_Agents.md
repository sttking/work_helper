# Learning to Remember: End-to-End Training of Memory Agents for Long-Context Reasoning

**Source** arXiv · 2026-02-13 · [original](https://arxiv.org/abs/2602.18493) · Kehao Zhang (ICT/CAS, University of Chinese Academy of Sciences), Shangtong Gui (Li Auto Inc.), Sheng Yang (Li Auto Inc.), Wei Chen (Li Auto Inc.), Yang Feng (ICT/CAS, UCAS)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Long-context LLMs and RAG systems **process information passively**, deferring state tracking, contradiction resolution, and evidence aggregation to query time, which makes them fragile on ultra-long streams with frequent updates. **Unified Memory Agent (UMA)** is a framework that **integrates memory operations and question answering end-to-end within a single RL policy**. It maintains a **dual memory** of a compact core summary (global context) and a structured Memory Bank (a key-value store supporting CRUD operations), and performs **active consolidation** during streaming. Across 13 datasets — including the new benchmark **Ledger-QA**, a continuous state-tracking diagnostic that derives latent value from cumulative updates — UMA **substantially surpasses** long-context and RAG baselines on dynamic reasoning/learning tasks while retaining competitive performance on standard retrieval benchmarks.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [Active Context Compression: Autonomous Memory Management in LLM Agents](260112_Focus_Active_Context_Compression.md) · 260112
- **prev** [Field-Theoretic Memory for AI Agents: Continuous Dynamics for Context Preservation](260131_Field_Theoretic_Memory_For_AI_Agents.md) · 260131
- **prev** [MemRL: Self-Evolving Agents via Runtime RL on Episodic Memory](260103_MemRL_Self_Evolving_Agents_Via_Runtime_RL.md) · 260103
- **prev** [ARC: Active and Reflection-driven Context Management for Long-Horizon Agents](260112_ARC_Active_Reflection_Driven_Context_Management.md) · 260112
- **prev** [Live-Evo: Online Evolution of Agentic Memory from Continuous Feedback](260202_Live_Evo_Online_Evolution_Of_Agentic_Memory.md) · 260202
- **prev** [MemSkill: Learning and Evolving Memory Skills for Self-Evolving Agents](260202_MemSkill_Learning_And_Evolving_Memory_Skills.md) · 260202
- **next** [Learning What to Remember: A Cognitively Grounded Multi-Factor Value Model for Agentic Memory](260611_Learning_What_To_Remember_Cognitively_Grounded_Multi_Factor_Value_Model_For_Agentic_Memory.md) · 260611 — Decomposes into an interpretable 7-factor value instead of opaque GRPO
- **next** [Diagnosing Retrieval vs. Utilization Bottlenecks in LLM Agent Memory](260302_Diagnosing_Retrieval_Vs_Utilization_Bottlenecks.md) · 260302
- **next** [MEMO: Memory-Augmented Model Context Optimization for Robust Multi-Turn Multi-Agent LLM Games](260309_MEMO_Memory_Augmented_Model_Context_Optimization.md) · 260309
- **next** [Escaping the Context Bottleneck: Active Context Curation for LLM Agents via Reinforcement Learning](260413_Escaping_Context_Bottleneck_Active_Context_Curation_RL.md) · 260413
- **rival** [Multi-Head Recurrent Memory Agents](260701_Paper_Multi_Head_Recurrent_Memory_Agents.md) · 260701 — trained end-to-end memory agent vs training-free architectural fix
