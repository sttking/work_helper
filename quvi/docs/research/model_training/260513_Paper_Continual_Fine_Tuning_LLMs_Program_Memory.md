# Continual Fine-Tuning of Large Language Models via Program Memory

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.13162) · Hung Le, Svetha Venkatesh (Deakin Applied AI Initiative, Deakin University, Australia)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In parameter-efficient continual fine-tuning of LLMs, catastrophic forgetting and the plasticity-stability trade-off are core problems. This paper proposes **ProCL**, a framework inspired by program memory in neuroscience — it organizes Low-Rank Adaptation (LoRA) parameters into **structured program memory slots** dynamically retrieved through **input-conditioned attention**. This enables rapid *localized* adaptation while **reserving capacity for future data**, and incrementally accumulates cross-task knowledge in a distributed representation. All operations happen entirely within the LoRA parameterization, so there is **no additional inference cost**. Experiments across six backbones (Llama-3.2-3B / Llama-3.1-8B / Qwen3-4B / Qwen3-8B / Flan-T5-Base / Flan-T5-Large), a QA curriculum and 3-/4-/15-task classification curricula show improved retention and reduced catastrophic forgetting against Seq-LoRA, EWC, Replay, O-LoRA and DEAL.

## Progression
- **prev** [MSSR: Memory-Aware Adaptive Replay for Continual LLM Fine-Tuning](260310_MSSR_Memory_Aware_Adaptive_Replay_Continual_LLM_Fine_Tuning.md) · 260310
- **prev** [Fine-Tuning Regimes Define Distinct Continual Learning Problems](260423_Fine_Tuning_Regimes_Define_Distinct_Continual_Learning_Problems.md) · 260423
- **peer** [On-Policy Replay for Continual Supervised Fine-Tuning](260528_On_Policy_Replay_Continual_Supervised_Fine_Tuning.md) · 260528
