# Grow, Don't Overwrite: Fine-tuning Without Forgetting

**Source** arXiv · 2026-03-09 · [original](https://arxiv.org/abs/2603.08647) · Dyah Adila (University of Wisconsin-Madison), Hanna Mazzawi, Benoit Dherin, Xavier Gonzalvo (Google Research)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**Where [Replaying Pre-Training Data Improves Fine-Tuning (260305)](260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md) showed the effectiveness of replay, this paper presents an alternative that avoids catastrophic forgetting by adding modules alone, without changing the weights.**

It proposes a function-preserving expansion method that solves the catastrophic forgetting arising during model adaptation (fine-tuning). It duplicates pretrained parameters inside the Transformer MLP submodule and applies a scaling correction, expanding model capacity while guaranteeing mathematical equivalence at initialization time. This approach removes the plasticity-stability trade-off, achieving new-task performance equivalent to full fine-tuning while retaining the original model's capabilities. With selective layer expansion, it shows performance equivalent to full-layer expansion while training only about 30% of the total parameters.

## Progression
- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617
- **prev** [QLoRA: Efficient Finetuning of Quantized LLMs](230523_QLoRA_Efficient_Finetuning_Of_Quantized_LLMs.md) · 230523
- **prev** [Replaying pre-training data improves fine-tuning](260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md) · 260305
- **next** [On Catastrophic Forgetting in Low-Rank Decomposition-Based Parameter-Efficient Fine-Tuning](260310_Catastrophic_Forgetting_Low_Rank_PEFT.md) · 260310
- **next** [MSSR: Memory-Aware Adaptive Replay for Continual LLM Fine-Tuning](260310_MSSR_Memory_Aware_Adaptive_Replay_Continual_LLM_Fine_Tuning.md) · 260310
- **next** [Why Fine-Tuning Encourages Hallucinations and How to Fix It](260416_Why_Fine_Tuning_Encourages_Hallucinations_And_How_To_Fix_It.md) · 260416
- **next** [Fine-Tuning Without Forgetting via Loss-Adaptive Learning Rates](260519_Paper_Fine_Tuning_Without_Forgetting_Via_Loss_Adaptive_Learning_Rates.md) · 260519
- **next** [Reasoning-Trace Collapse: Evaluating the Loss of Explicit Reasoning During Fine-Tuning](260520_Reasoning_Trace_Collapse_Loss_Explicit_Reasoning_During_Fine_Tuning.md) · 260520
