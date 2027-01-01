# Beyond LoRA vs. Full Fine-Tuning: Gradient-Guided Optimizer Routing for LLM Adaptation

**Source** arXiv preprint · 2026-05-08 · [original](https://arxiv.org/abs/2605.07111) · Haozhan Tang (**CMU** & Tsinghua), Xiuqi Zhu\*, Xinyin Zhang\* , Virginia Smith, Kevin Kuo (corresponding) — **Carnegie Mellon University**; Boxun Li — **Infinigence AI** (\*equal contribution)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/11785T23/molf.git

## Abstract

In LLM fine-tuning, FFT (Full Fine-Tuning) provides the representational plasticity needed for high-entropy knowledge injection, but LoRA sometimes matches or surpasses FFT on low-rank tasks. Demonstrating both trends on SQL, Medical QA, Counterfactual Knowledge, and others, the paper shows that relying on a single static architecture is structurally limited. This paper proposes **MoLF (Mixture of LoRA and Full Fine-Tuning)** — a unified framework that navigates continuously between FFT and LoRA. MoLF routes updates to the two experts at the **optimizer level** and guarantees an exact gradient to both experts, stabilizing the training dynamics. For memory-constrained environments, it also provides **MoLF-Efficient**, which freezes the base weights and routes only between two LoRA experts (of different rank). MoLF "either **improves on** or stays within 1.5% of the better of FFT and LoRA across all settings," while MoLF-Efficient outperforms prior adaptive LoRA "**by up to** 20% on Fact and 9% on Med and SQL."

**The trade-off in one line** (Fig. 1): "**FFT excels on high-entropy factual domains while LoRA supplies the regularization needed to preserve pre-trained reasoning during adaptation**," and MoLF works by "**shifting sparsity to the optimization step**" so that "every expert receives full-batch gradient signals throughout training."

**Datasets**: Fact = **CounterFact** (metric: Efficacy Score), Med = **MedMCQA** (accuracy), SQL = **Gretel synthetic Text-to-SQL** (accuracy). All fine-tuning ran on **a single NVIDIA H100 or RTX PRO 6000 Blackwell GPU**.

## Progression
- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617
- **prev** [QLoRA: Efficient Finetuning of Quantized LLMs](230523_QLoRA_Efficient_Finetuning_Of_Quantized_LLMs.md) · 230523
- **rival** [The Fine-Tuning Trap: Evaluating Negative Transfer and the Role of PEFT in Sub-1B Mathematical Reasoning](260605_The_Fine_Tuning_Trap_Negative_Transfer_PEFT_Sub_1B_Mathematical_Reasoning.md) · 260605 — LoRA/Full routing (premised on both being valid) vs avoiding Full FT altogether below 1B
