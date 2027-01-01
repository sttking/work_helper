# LSTM-MAS: A Long Short-Term Memory Inspired Multi-Agent System for Long-Context Understanding

**Source** arXiv · 2026-01-17 · [original](https://arxiv.org/abs/2601.11913) · Yichen Jiang, Peng Ye, Jiakang Yuan, Chongjun Tu, Lei Bai, Tao Chen
**Difficulty** L2 · **Verdict** CORE

## Abstract

An LLM's long-text processing performance degrades as context length grows, and existing multi-agent approaches suffer from error accumulation and hallucination propagation. **LSTM-MAS** is a **training-free** multi-agent framework inspired by the gating mechanism of [LSTM (971115)](../foundations/971115_Long_Short_Term_Memory.md), placing **four specialized agents** (Worker, Filter, Judge, Manager) at each node of a chain structure to control information flow. The Worker handles segment analysis, the Filter handles redundancy removal, the Judge handles error detection, and the Manager handles final synthesis — corresponding respectively to the LSTM's Input Gate, Forget Gate, CEC, and Output Gate. Across the four benchmarks NarrativeQA, Qasper, HotpotQA, and MuSiQue, it achieves roughly **41-122% performance gains** over existing multi-agent approaches.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [AOI: Context-Aware Multi-Agent Operations via Dynamic Scheduling and Hierarchical Memory Compression](251215_AOI_Context_Aware_Multi_Agent_Operations.md) · 251215
- **prev** [Long Short-Term Memory](../foundations/971115_Long_Short_Term_Memory.md) · 971115
- **prev** [LongAgent: Scaling Language Models to 128k Context through Multi-Agent Collaboration](240218_LongAgent_Scaling_Language_Models_128k_Context_Multi_Agent_Collaboration.md) · 240218 — LSTM-MAS differentiates from LONGAGENT parallel aggregation with a gated sequential chain
- **prev** [Chain of Agents: Large Language Models Collaborating on Long-Context Tasks](240604_Chain_Of_Agents_LLMs_Collaborating_On_Long_Context_Tasks.md) · 240604 — LSTM-MAS adds LSTM-style gating agents to CoA simple pass-through chain
- **next** [E-mem: Multi-agent based Episodic Context Reconstruction](260129_E_Mem_Multi_Agent_Episodic_Context_Reconstruction.md) · 260129
- **next** [Self-Evolving Multi-Agent Systems via Decentralized Memory](260522_Paper_Self_Evolving_Multi_Agent_Systems_Decentralized_Memory.md) · 260522
