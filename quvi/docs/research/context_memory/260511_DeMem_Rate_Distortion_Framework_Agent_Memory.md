# Remember the Decision, Not the Description: A Rate-Distortion Framework for Agent Memory

**Source** arXiv preprint · 2026-05-11 · [original](https://arxiv.org/abs/2605.10870) · Mingxi Zou, Langzhang Liang, Zhuo Wang (Fudan); Zhihan Guo, Irwin King (CUHK); Qifan Wang (Meta AI); Qingsong Wen (Squirrel Ai Learning); Lizhen Qu (Monash)\*; Zenglin Xu (Shanghai Academy of AI for Science / Fudan)\* — \*corresponding
**Difficulty** L4 · **Verdict** CORE

## Abstract

For language agents operating under a limited memory budget, this paper addresses the essential question of "what should be remembered" by proposing a **decision-centric** rate-distortion framework in place of the conventional descriptive priority. The key insight is that the value of memory lies not in faithfully describing the past, but in enabling sound decisions by **preserving the distinctions between histories that ought to be separated**. The online memory learner that realizes this, **DeMem**, refines a partition only when there is data-grounded evidence that a shared state induces decision conflict. On a synthetic diagnostic task and a long-horizon dialogue benchmark, it demonstrates consistent performance gains and a near-minimax regret guarantee under the same runtime budget.

## Progression
- **prev** [MemFactory: Unified Inference & Training Framework for Agent Memory](260331_MemFactory_Unified_Inference_Training_Framework_Agent_Memory.md) · 260331
- **prev** [Aligning Progress and Feasibility: A Neuro-Symbolic Dual Memory Framework for Long-Horizon LLM Agents](260403_Neuro_Symbolic_Dual_Memory_Long_Horizon_Agents.md) · 260403
- **prev** [FSFM: A Biologically-Inspired Framework for Selective Forgetting of Agent Memory](260422_FSFM_Biologically_Inspired_Selective_Forgetting_Agent_Memory.md) · 260422
- **next** [What to Keep, What to Forget: A Rate--Distortion View of Memory Compaction in LLMs and Agents](260709_Paper_What_To_Keep_What_To_Forget_Rate_Distortion_View_Of_Memory_Compaction.md) · 260709 — broadens the same rate-distortion lens across four compaction communities without a new bound
- **peer** [Context by Distinct Information: An Auditable Dirichlet-Process Working Memory for Long, Redundant Context Streams](260711_Paper_Context_By_Distinct_Information_Auditable_Dirichlet_Process_Working_Memory.md) · 260711
