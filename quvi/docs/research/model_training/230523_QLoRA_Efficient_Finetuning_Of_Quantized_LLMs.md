# QLoRA: Efficient Finetuning of Quantized LLMs

**Source** NeurIPS 2023 · 2023-05-23 · [original](https://arxiv.org/abs/2305.14314) · Tim Dettmers, Artidoro Pagnoni, Ari Holtzman, Luke Zettlemoyer (University of Washington)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**[LoRA(210617)](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) cut trainable parameters 10,000× via low-rank decomposition, but the base model stayed at 16-bit, so large models still needed multiple GPUs.** QLoRA is a memory-efficient technique that combines a Low-Rank Adapter with a **4-bit quantized pretrained model**, making it possible to fine-tune a 65B-parameter model on a **single 48GB GPU**. There are three core technical innovations: (1) **4-bit NormalFloat (NF4)** — a quantization data type that is information-theoretically optimal for normally-distributed weights, (2) **Double Quantization** — re-quantizing the quantization constants themselves for an additional ~0.37 bits per parameter of savings on average, (3) **Paged Optimizers** — automatic paging to CPU memory during GPU memory spikes. The **Guanaco** model trained with these reaches **99.3% of ChatGPT's performance** on the Vicuna benchmark with 24 hours of single-GPU training. Through a large-scale analysis of **more than 1,000 models spanning 80M to 65B parameters across 8 instruction datasets**, it demonstrates that data quality matters more than dataset size — *for chatbot ability specifically*, a qualification the paper is careful about (see "benchmark orthogonality" below).

## Progression
- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617
- **next** [Grow, Don't Overwrite: Fine-tuning Without Forgetting](260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md) · 260309
- **next** [On Catastrophic Forgetting in Low-Rank Decomposition-Based Parameter-Efficient Fine-Tuning](260310_Catastrophic_Forgetting_Low_Rank_PEFT.md) · 260310
- **next** [SlideFormer: An Efficient Heterogeneous Co-Design for Fine-Tuning on a Single GPU](260317_SlideFormer_Efficient_Heterogeneous_Fine_Tuning_Single_GPU.md) · 260317
- **next** [Beyond LoRA vs. Full Fine-Tuning: Gradient-Guided Optimizer Routing for LLM Adaptation](260508_Paper_MoLF_Gradient_Guided_Optimizer_Routing_LLM_Adaptation.md) · 260508
