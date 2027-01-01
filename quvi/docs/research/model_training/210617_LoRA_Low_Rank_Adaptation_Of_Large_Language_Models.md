# LoRA: Low-Rank Adaptation of Large Language Models

**Source** ICLR 2022 · 2021-06-17 · [original](https://arxiv.org/abs/2106.09685) · Edward J. Hu, Yelong Shen, Phillip Wallis, Zeyuan Allen-Zhu, Yuanzhi Li, Shean Wang, Lu Wang, Weizhu Chen (Microsoft)
**Difficulty** L3 · **Verdict** STAR

## Abstract

Fine-tuning all parameters of a large pre-trained language model becomes impractical as model size grows. **LoRA** freezes the pre-trained weights and injects trainable **low-rank decomposition matrices** into each Transformer layer to adapt to downstream tasks. On GPT-3 175B it **reduces trainable parameters 10,000x** and **cuts GPU memory requirements 3x**, while achieving performance equal to or better than full fine-tuning. It adds no inference latency, and a single model can serve many tasks by swapping per-task LoRA modules.

## Progression
- **next** [Unsupervised Identification and Removal of Spurious Correlations During Fine-Tuning](260526_Unsupervised_Identification_And_Removal_Of_Spurious_Correlations_During_Fine_Tuning.md) · 260526 — Diagnoses LoRA deltas as spurious
- **next** [Compress then Merge: From Multiple LoRAs into One Low-Rank Adapter](260602_Compress_Then_Merge_From_Multiple_LoRAs_Into_One_Low_Rank_Adapter.md) · 260602 — LoRA single adapter
- **next** [Domain-Adapted Small Language Models with Hybrid Post-Processing: Achieving Cost-Efficient, Low-Latency Multi-Label Structured Prediction via LoRA Fine-Tuning on Scarce Data](260604_Domain_Adapted_Small_Language_Models_With_Hybrid_Post_Processing_Multi_Label_Structured_Prediction.md) · 260604 — The origin of the LoRA technique
- **next** [QLoRA: Efficient Finetuning of Quantized LLMs](230523_QLoRA_Efficient_Finetuning_Of_Quantized_LLMs.md) · 230523
- **next** [RFT, DPO, SFT: Fine-tuning with OpenAI](250623_blog_rft_dpo_sft_finetuning_with_openai.md) · 250623
- **next** [Stuffing Context is not Memory, Updating Weights is](251229_stuffing_context_not_memory_updating_weights.md) · 251229
- **next** [Grow, Don't Overwrite: Fine-tuning Without Forgetting](260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md) · 260309
- **next** [On Catastrophic Forgetting in Low-Rank Decomposition-Based Parameter-Efficient Fine-Tuning](260310_Catastrophic_Forgetting_Low_Rank_PEFT.md) · 260310
- **next** [Beyond LoRA vs. Full Fine-Tuning: Gradient-Guided Optimizer Routing for LLM Adaptation](260508_Paper_MoLF_Gradient_Guided_Optimizer_Routing_LLM_Adaptation.md) · 260508
- **next** [Skill Weaving: Efficient LLM Improvement via Modular Skillpacks](260521_SkillWeave_Efficient_LLM_Improvement_Via_Modular_Skillpacks.md) · 260521
- **next** [AgentTuning: Enabling Generalized Agent Abilities for LLMs](231019_AgentTuning_Enabling_Generalized_Agent_Abilities.md) · 231019 — AgentTuning differentiates: full FT on agent trajectories vs LoRA task-specific adapters
- **next** [How Many Bits Can an Adapter Write? Measuring the Capacity and Memorization of Parameter-Efficient Fine-Tuning](260723_Paper_How_Many_Bits_Can_An_Adapter_Write_Measuring_The_Capacity_And_Memorization_Of_Parameter_Efficient_Fine_Tuning.md) · 260723 — reframes the LoRA adapter from skill delta to data record with a measured bit budget
- **next** [The Intruder Threshold: A Spectral Law for LoRA Fine-Tuning](260726_Paper_Intruder_Threshold_Spectral_Law_For_LoRA_Fine_Tuning.md) · 260726 — prices update strength, the parameter LoRA left implicit beside rank
