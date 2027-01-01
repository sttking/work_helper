# MSSR: Memory-Aware Adaptive Replay for Continual LLM Fine-Tuning

**Source** arXiv · 2026-03-10 · [original](https://arxiv.org/abs/2603.09892) · Yiyang Lu, Jianlong Chen, Hongyuan Zha (**CUHK-Shenzhen**) · Yu He (**Nanjing University**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**In the forgetting-mitigation progression of [Replaying Pre-Training Data (260305)](260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md) and "Grow-Dont-Overwrite" (260309), MSSR introduces a multi-stage skill replay mechanism.**

This paper proposes an experience replay framework to solve the catastrophic forgetting problem that arises during continual fine-tuning of LLMs deployed in dynamic environments. The core idea is to **estimate sample-level memory strength** and, based on it, **schedule rehearsal at adaptive intervals**. Inspired by the cognitive-science concept of memory strength, it estimates how well each training sample is remembered by the model and preferentially retrains samples at high risk of being forgotten. Tested across 11 sequential tasks on 3 backbone models, it shows superior performance over existing replay-based approaches, achieving strong gains especially on reasoning-intensive tasks and multiple-choice benchmarks.

## Progression
- **prev** [Replaying pre-training data improves fine-tuning](260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md) · 260305
- **prev** [Grow, Don't Overwrite: Fine-tuning Without Forgetting](260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md) · 260309
- **next** [Continual Calibration: Coverage Can Collapse Before Accuracy in Lifelong LLM Fine-Tuning](260427_Continual_Calibration_Coverage_Collapse_Lifelong_LLM_Fine_Tuning.md) · 260427
- **next** [Continual Fine-Tuning of Large Language Models via Program Memory](260513_Paper_Continual_Fine_Tuning_LLMs_Program_Memory.md) · 260513
- **peer** [On-Policy Replay for Continual Supervised Fine-Tuning](260528_On_Policy_Replay_Continual_Supervised_Fine_Tuning.md) · 260528 · [On Catastrophic Forgetting in Low-Rank Decomposition-Based Parameter-Efficient Fine-Tuning](260310_Catastrophic_Forgetting_Low_Rank_PEFT.md) · 260310
