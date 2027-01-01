# On Catastrophic Forgetting in Low-Rank Decomposition-Based Parameter-Efficient Fine-Tuning

**Source** arXiv · 2026-03-10 · [original](https://arxiv.org/abs/2603.09684) · Muhammad Ahmad, Jingjing Zheng, Yankai Cao
**Difficulty** L2 · **Verdict** CORE

## Abstract

**Whereas in the MT(paper)-6 forgetting progression [Replaying Pre-Training Data (260305)](260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md) · [Grow, Don't Overwrite (260309)](260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md) · [MSSR (260310)](260310_MSSR_Memory_Aware_Adaptive_Replay_Continual_LLM_Fine_Tuning.md) proposed mitigation mechanisms, this paper is a diagnostic approach that quantifies catastrophic forgetting in the low-rank PEFT setting.**

A short (6-page) empirical study of how low-rank decomposition-based PEFT methods are affected by catastrophic forgetting in sequential learning. ⚠️ **The evidence base is vision, not language**: ViT-Base and ViT-Large over four sequential image-classification tasks (CUB-200-2011, EuroSat, Intel scenes, sports). No language model is evaluated, so every claim below transfers to NL2SQL by analogy only. It shows that the geometry and parameterization of the update subspace are key factors in forgetting. Methods that restrict updates to a small, shared matrix subspace are vulnerable to task interference, whereas tensor-based decomposition (e.g., LoRETTA) captures rich structural information even within an ultra-compact budget and thereby mitigates forgetting, and structurally aligned parameterizations (e.g., WeGeFT) preserve the pretrained representations. The paper emphasizes that update-subspace design is a key factor in continual learning, and provides practical guidelines for selecting efficient adaptation strategies in sequential-learning settings.

## Progression
- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617
- **prev** [QLoRA: Efficient Finetuning of Quantized LLMs](230523_QLoRA_Efficient_Finetuning_Of_Quantized_LLMs.md) · 230523
- **prev** [Replaying pre-training data improves fine-tuning](260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md) · 260305
- **prev** [Grow, Don't Overwrite: Fine-tuning Without Forgetting](260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md) · 260309
- **next** [Why Supervised Fine-Tuning Fails to Learn: A Systematic Study of Incomplete Learning in Large Language Models](260411_Why_SFT_Fails_To_Learn_Incomplete_Learning.md) · 260411
- **next** [Fine-Tuning Without Forgetting via Loss-Adaptive Learning Rates](260519_Paper_Fine_Tuning_Without_Forgetting_Via_Loss_Adaptive_Learning_Rates.md) · 260519
- **next** [Reasoning-Trace Collapse: Evaluating the Loss of Explicit Reasoning During Fine-Tuning](260520_Reasoning_Trace_Collapse_Loss_Explicit_Reasoning_During_Fine_Tuning.md) · 260520
- **peer** [The Fine-Tuning Trap: Evaluating Negative Transfer and the Role of PEFT in Sub-1B Mathematical Reasoning](260605_The_Fine_Tuning_Trap_Negative_Transfer_PEFT_Sub_1B_Mathematical_Reasoning.md) · 260605 · [MSSR: Memory-Aware Adaptive Replay for Continual LLM Fine-Tuning](260310_MSSR_Memory_Aware_Adaptive_Replay_Continual_LLM_Fine_Tuning.md) · 260310
