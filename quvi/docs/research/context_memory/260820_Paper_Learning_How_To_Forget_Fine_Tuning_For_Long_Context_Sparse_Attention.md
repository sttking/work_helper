# Learning how to Forget: Fine-tuning for Long-Context Sparse Attention

**Source** arXiv preprint · 2026-08-20 · [original](https://arxiv.org/abs/2608.19920) · Matthias Seeger, Zeyu Zhang, Vihang Patil, Konstantinos Benidis, Sebastian Schelter
**Difficulty** L3 · **Verdict** CORE

## Abstract

A large literature makes long-context *inference* affordable by KV-cache selection and sparse attention — but the model is always trained with **exact** attention and then asked to survive an eviction policy it has never seen. This paper provides a fine-tuning method that **works for any KV-cache policy, runs on a moderate hardware budget (a single 40 GB A100), and lets the model co-adapt with the policy**, often outperforming models trained with exact attention via sequence parallelism. It also ships a much faster implementation of **H2O** (the leading policy in its experiments), including Triton code returning summed attention weights alongside a FlashInfer SDPA kernel.

## Progression
- **prev** [Mi-Memory: A Lifecycle Memory Framework for Personal AI](260721_Paper_Mi_Memory_A_Lifecycle_Memory_Framework_For_Personal_AI.md) · 260721
- **rival** [Learning When to Attend: Conditional Memory Access for Long-Context LLMs](260318_Learning_When_To_Attend_Conditional_Memory_Access.md) · 260318 — learns the routing policy vs. holds the policy fixed and adapts the weights to it
- **peer** [CommitKV: Lifecycle-Aware KV Cache Compression via Commit Transitions for Multi-Turn Agents](260808_Paper_CommitKV_Lifecycle_Aware_KV_Cache_Compression_Via_Commit_Transitions_For_Multi_Turn_Agents.md) · 260808 · [LiveMem: Maintaining Memory State Continuity in Long-Running LLM Inference](260803_Paper_LiveMem_Maintaining_Memory_State_Continuity_In_Long_Running_LLM_Inference.md) · 260803
