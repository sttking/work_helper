# Replaying pre-training data improves fine-tuning

**Source** arXiv · 2026-03-05 · [original](https://arxiv.org/abs/2603.04964) · Suhas Kotha, Percy Liang (Stanford University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This work systematically studies whether replaying generic pre-training data during fine-tuning improves specialized-task performance. In controlled experiments on a 150M-parameter model, generic replay achieves data-efficiency gains of up to **1.87×** in fine-tuning and up to **2.06×** in mid-training. Key finding: replay yields larger gains the more the target data lies in a domain under-represented in pre-training. Real-world validation on Llama 3.1 8B also confirmed a +4.5% agentic web-navigation success rate and +2% Basque QA accuracy.

## Progression
- **prev** [Building Specialized AI Without Sacrificing Intelligence: Nova Forge Data Mixing](260303_Nova_Forge_Data_Mixing.md) · 260303
- **next** [Grow, Don't Overwrite: Fine-tuning Without Forgetting](260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md) · 260309
- **next** [On Catastrophic Forgetting in Low-Rank Decomposition-Based Parameter-Efficient Fine-Tuning](260310_Catastrophic_Forgetting_Low_Rank_PEFT.md) · 260310
- **next** [MSSR: Memory-Aware Adaptive Replay for Continual LLM Fine-Tuning](260310_MSSR_Memory_Aware_Adaptive_Replay_Continual_LLM_Fine_Tuning.md) · 260310
- **next** [Why Supervised Fine-Tuning Fails to Learn: A Systematic Study of Incomplete Learning in Large Language Models](260411_Why_SFT_Fails_To_Learn_Incomplete_Learning.md) · 260411
- **next** [Learning to Fine-tune Foundation Models under Resource Limitations](260712_Paper_Learning_To_Fine_Tune_Foundation_Models_Under_Resource_Limitations.md) · 260712 — continual-FT origin (per-step data recipe); complementary to accept/skip trigger
