# MemFactory: Unified Inference & Training Framework for Agent Memory

**Source** arXiv preprint · 2026-03-31 · [original](https://arxiv.org/abs/2603.29493) · Ziliang Guo, Ziheng Li, Zhiyu Li (**MemTensor** — `lizy@memtensor.cn`, corresponding/team lead)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/Valsure/MemFactory

## Abstract

Memory-augmented LLMs are essential for developing long-lived AI agents, and recently the optimization of memory operations (extraction, update, retrieval) via RL has emerged as a promising research direction. However, existing implementations are fragmented and task-specific, lacking unified infrastructure for integration, training, and evaluation. This paper proposes MemFactory, the first unified, highly modular training and inference framework for memory-augmented agents. Inspired by LLaMA-Factory, it abstracts the memory lifecycle into atomic, plug-and-play components, providing a "Lego block"-style architecture. It natively integrates GRPO to support fine-tuning of memory-management policies based on multi-dimensional environment rewards, and supports the latest paradigms such as Memory-R1, RMM, and MemAgent out-of-the-box. In experiments based on the MemAgent architecture, it achieves relative gains of **up to 14.8%** over the corresponding base models. Read the results table before quoting that figure: 14.8% is the *average-score* gain for the **smaller** base model (Qwen3-1.7B), whose **out-of-distribution score actually falls** in the same run; the larger Qwen3-4B-Instruct gains a more modest **7.3%** but is the configuration that improves uniformly, OOD included.

## Progression
- **next** [Remember the Decision, Not the Description: A Rate-Distortion Framework for Agent Memory](260511_DeMem_Rate_Distortion_Framework_Agent_Memory.md) · 260511
- **peer** [When Does Memory Help Multi-Trajectory Inference for Tool-Use LLM Agents?](260527_When_Does_Memory_Help_Multi_Trajectory_Inference_Tool_Use_LLM_Agents.md) · 260527 · [MemTools: A Unified Research Framework for Interoperable Agent Memory](260723_Paper_MemTools_Unified_Research_Framework_For_Interoperable_Agent_Memory.md) · 260723
