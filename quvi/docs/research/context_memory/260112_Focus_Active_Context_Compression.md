# Active Context Compression: Autonomous Memory Management in LLM Agents

**Source** arXiv · 2026-01-12 · [original](https://arxiv.org/abs/2601.07190) · Nikhil Verma
**Difficulty** L2 · **Verdict** CORE

## Abstract

When an LLM-based agent performs long-horizon software engineering tasks, the **Context Bloat** problem becomes severe -- as interaction history accumulates, computational cost rises, response time degrades, and reasoning quality drops due to irrelevant past errors, all at once. **Focus** is an architecture that lets an agent **manage memory autonomously** without an external summarization system. Inspired by the exploration strategy of slime mold, the agent condenses its core learnings into a permanent **Knowledge block** and actively deletes the raw interaction history. Tested with Claude Haiku 4.5 on 5 SWE-bench Lite instances, it achieved a **22.7% token reduction** (14.9M -> 11.5M) while holding accuracy at the same 60%, and showed up to **57% savings** on individual instances.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [PAACE: A Plan-Aware Automated Agent Context Engineering Framework](251218_PAACE_Plan_Aware_Automated_Agent_Context_Engineering.md) · 251218
- **next** [Multi-Head Recurrent Memory Agents](260701_Paper_Multi_Head_Recurrent_Memory_Agents.md) · 260701 — active compression: agent-invoked focus vs deterministic LRU head rotation
- **next** [Learning to Remember: End-to-End Training of Memory Agents](260213_UMA_Learning_To_Remember_Memory_Agents.md) · 260213
- **next** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **next** [Developing Adaptive Context Compression Techniques for Large Language Models in Long-Running Interactions](260331_Developing_Adaptive_Context_Compression_LLMs_Long_Running_Interactions.md) · 260331
- **peer** [ARC: Active and Reflection-driven Context Management for Long-Horizon Agents](260112_ARC_Active_Reflection_Driven_Context_Management.md) · 260112
