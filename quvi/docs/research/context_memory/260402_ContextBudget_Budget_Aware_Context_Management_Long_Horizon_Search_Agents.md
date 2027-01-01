# ContextBudget: Budget-Aware Context Management for Long-Horizon Search Agents

**Source** arXiv preprint · 2026-04-02 · [original](https://arxiv.org/abs/2604.01664) · Yong Wu, BinBin Lin (Zhejiang University), YanZhao Zheng, TianZe Xu, ZhenTao Zhang, YuanQiang Yu, JiHuai Zhu, Chao Ma, BaoHua Dong, HangCheng Zhu, RuoHui Huang, Gang Yu (Alibaba Group)
**Difficulty** L3 · **Verdict** CORE

## Abstract
LLM-based agents show strong potential in long-horizon reasoning, but their context budget is constrained by the memory·latency·cost limits of the deployment environment. As the interaction history grows longer, a tradeoff arises between preserving past information and staying within the context limit. This paper proposes Budget-Aware Context Management (BACM), formulating context management as a **sequential decision problem under a context budget constraint**. BACM-RL learns compression strategies under diverse budget conditions via curriculum-based reinforcement learning, and on compositional multi-objective QA and long-horizon web browsing benchmarks achieves a **performance gain of more than 1.6×** over the previous strongest baseline at high-complexity settings.

## Progression
- **prev** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **prev** [ContextEvolve: Multi-Agent Context Compression for Systems Code Optimization](260201_ContextEvolve_Multi_Agent_Context_Compression.md) · 260201
- **peer** [Tool-Schema Compression Enables Agentic RAG Under Constrained Context Budgets](260524_Paper_Tool_Schema_Compression_Enables_Agentic_RAG_Under_Constrained_Context_Budgets.md) · 260524 · [Memex(RL): Scaling Long-Horizon LLM Agents via Indexed Experience Memory](260304_Memex_RL_Scaling_Long_Horizon_LLM_Agents_Indexed_Experience_Memory.md) · 260304 · [EMBER: Efficient Memory via Budgeted Evidence Retention for Long-Horizon Agents](260604_Paper_EMBER_Efficient_Memory_Budgeted_Evidence_Retention_Long_Horizon_Agents.md) · 260604
