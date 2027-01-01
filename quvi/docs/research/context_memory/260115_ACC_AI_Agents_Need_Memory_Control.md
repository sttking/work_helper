# AI Agents Need Memory Control Over More Context

**Source** arXiv · 2026-01-15 · [original](https://arxiv.org/abs/2601.11653) · Fouad Bousetouane (The University of Chicago, USA) — single author
**Difficulty** L2 · **Verdict** CORE

## Abstract

Addresses how, in long-horizon AI agent deployments, performance degrades as interactions continue — through loss of constraint focus, error accumulation, memory-induced drift, and the like. Existing transcript-replay approaches amplify noise, and retrieval-only approaches inject unverified, stale information, destabilizing agent behavior. This paper proposes the **Agent Cognitive Compressor (ACC)**, which maintains a bounded structured cognitive state instead of an unbounded transcript accumulation, thereby separating artifact retrieval from permanent memory commitment. Across 4 domains — IT operations, cybersecurity, healthcare, finance — running 600 live evaluations (30,000 turns total), ACC keeps hallucination and drift at near-0% while achieving a bounded memory footprint.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [MemAct: Memory as Action for Autonomous Context Curation](251014_MemAct_Memory_As_Action_Autonomous_Context_Curation.md) · 251014
- **prev** [PAACE: A Plan-Aware Automated Agent Context Engineering Framework](251218_PAACE_Plan_Aware_Automated_Agent_Context_Engineering.md) · 251218
- **prev** [ARC: Active and Reflection-driven Context Management for Long-Horizon Agents](260112_ARC_Active_Reflection_Driven_Context_Management.md) · 260112
- **prev** [Active Context Compression: Autonomous Memory Management in LLM Agents](260112_Focus_Active_Context_Compression.md) · 260112
- **next** [InfMem: Learning System-2 Memory Control for Long-Context Agent](260202_InfMem_Learning_System2_Memory_Control.md) · 260202
- **next** [Dynamic Long Context Reasoning over Compressed Memory via RL](260209_Dynamic_Long_Context_Reasoning_Compressed_Memory_Via_RL.md) · 260209
- **next** [Neural Paging: Context Management for Turing-Complete Agents](260211_Neural_Paging_Context_Management_Turing_Complete_Agents.md) · 260211
- **next** [MEMO: Memory-Augmented Model Context Optimization for Robust Multi-Turn Multi-Agent LLM Games](260309_MEMO_Memory_Augmented_Model_Context_Optimization.md) · 260309
- **next** [ContextBudget: Budget-Aware Context Management for Long-Horizon Search Agents](260402_ContextBudget_Budget_Aware_Context_Management_Long_Horizon_Search_Agents.md) · 260402
