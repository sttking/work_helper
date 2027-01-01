# ContextEvolve: Multi-Agent Context Compression for Systems Code Optimization

**Source** arXiv · 2026-02-01 · [original](https://arxiv.org/abs/2602.02597) · Hongyuan Su, Yu Zheng, Yong Li
**Difficulty** L2 · **Verdict** CORE

## Abstract

A multi-agent framework that addresses the problem of managing the context that accumulates during LLM-driven optimization of performance-critical algorithms. ContextEvolve decomposes the optimization context into three orthogonal dimensions, each managed by a specialized agent: (1) the **Summarizer Agent**, which semantically abstracts code, (2) the **Navigator Agent**, which extracts the optimization direction from trajectories, and (3) the **Sampler Agent**, which manages the experience distribution through priority-based retrieval. This structure forms a **functional isomorphism** with RL's state representation, policy gradient, and experience replay. The abstract's headline is "outperforms state-of-the-art baselines by 33.3% while reducing token consumption by 29.0%" on the ADRS benchmark — but **both figures are best-case, not averages**: 33.3% is the single Load Balancing task (the other four tasks are +5.1%, +8.2%, +0.9%, +6.0%), and the body reports mean token reduction of **17.3%**, reaching "nearly 30%" only on complex tasks. The framing motivation is that test-time RL offers high search efficiency but needs parameter updates infeasible under API-only access, so ContextEvolve targets "RL-level search efficiency under strict parameter-blind constraints."

## Progression
- **next** [LightThinker++: From Reasoning Compression to Memory Management](260404_LightThinkerPP_From_Reasoning_Compression_To_Memory_Management.md) · 260404
- **next** [ContextBudget: Budget-Aware Context Management for Long-Horizon Search Agents](260402_ContextBudget_Budget_Aware_Context_Management_Long_Horizon_Search_Agents.md) · 260402
- **next** [Developing Adaptive Context Compression Techniques for Large Language Models in Long-Running Interactions](260331_Developing_Adaptive_Context_Compression_LLMs_Long_Running_Interactions.md) · 260331
