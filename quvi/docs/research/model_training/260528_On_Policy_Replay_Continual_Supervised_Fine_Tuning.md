# On-Policy Replay for Continual Supervised Fine-Tuning

**Source** arXiv preprint · 2026-05-28 · [original](https://arxiv.org/abs/2605.29495) · Yan Chen, Taojie Zhu, Meng Zhang, Xin Chen, Jiaqi Huang, Dongyang Xu, Yizhi Wang (**Tsinghua University, Alibaba Group**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Continual SFT is the de facto standard recipe for adapting an LLM to a stream of downstream tasks, but it suffers catastrophic forgetting of initial capabilities.
**Whereas [Continual Calibration Coverage Collapse(260427)](260427_Continual_Calibration_Coverage_Collapse_Lifelong_LLM_Fine_Tuning.md) exposed a failure mode in which calibration and coverage collapse under fixed-buffer replay alone, this paper — without a teacher or auxiliary loss — has the latest checkpoint directly roll out past prompts and replays the on-policy responses filtered by task reward, cutting |BWT| by 46% versus tuned Vanilla Replay on TRACE.**
This paper proposes **On-Policy Replay (OPR)**: roll out the most recent checkpoint over a small set of past prompts (a small budget), filter the generations by task reward, and replay the surviving (prompt, model response) pairs as ordinary SFT examples. This approach uses no teacher network or auxiliary loss. Evaluated on the TRACE benchmark with three instruction-tuned backbones (Qwen2.5-7B-Instruct, Qwen3-8B, Llama3.1-8B-Instruct), OPR shows consistent improvement in reducing forgetting, cutting |BWT| by **42–46%** versus the tuned Vanilla Replay baseline. The mechanism is an **implicit KL bound**: high-reward rollouts necessarily lie in high-likelihood regions of the previous policy, so replaying them constrains the per-update KL through the *data distribution* instead of a loss term.

## Progression
- **prev** [Continual Calibration: Coverage Can Collapse Before Accuracy in Lifelong LLM Fine-Tuning](260427_Continual_Calibration_Coverage_Collapse_Lifelong_LLM_Fine_Tuning.md) · 260427
- **peer** [MSSR: Memory-Aware Adaptive Replay for Continual LLM Fine-Tuning](260310_MSSR_Memory_Aware_Adaptive_Replay_Continual_LLM_Fine_Tuning.md) · 260310 · [Continual Fine-Tuning of Large Language Models via Program Memory](260513_Paper_Continual_Fine_Tuning_LLMs_Program_Memory.md) · 260513
- **see also** [Post-Training is About States, Not Tokens: A State Distribution View of SFT, RL, and On-Policy Distillation](260521_Paper_Post_Training_About_States_Not_Tokens_State_Distribution_View.md) · 260521
