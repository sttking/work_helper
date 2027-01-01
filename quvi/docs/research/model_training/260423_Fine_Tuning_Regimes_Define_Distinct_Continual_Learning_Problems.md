# Fine-Tuning Regimes Define Distinct Continual Learning Problems

**Source** arXiv preprint · 2026-04-23 · [original](https://arxiv.org/abs/2604.21927) · Paul-Tiberiu Iordache (**Bitdefender**, Romania), Elena Burceanu (**Bitdefender** / Politehnica University of Bucharest), **Mihai Dascalu** (Politehnica University of Bucharest) — ⚠️ the record listed only two of the three authors
**Difficulty** L3 · **Verdict** CORE
- **Venue note**: "submitted to the IEEE for possible publication"

## Abstract

**This paper demonstrates that the trainable parameter subspace is itself a distinct evaluation axis, and by establishing a regime taxonomy, elevates the MT(paper)-6 continual learning progression from method comparison to regime sensitivity analysis.**

Continual learning (CL) research has proceeded by holding the fine-tuning regime fixed when comparing methods. This paper argues that **the trainable parameter subspace is itself a distinct evaluation variable**, and demonstrates this quantitatively. It runs a cross-product experiment over 4 methods (online EWC, LwF, SI, GEM), 5 datasets (MNIST/Fashion-MNIST/KMNIST/QMNIST/CIFAR-100), and 5 trainable depth regimes (e.g., last layer / part of the backbone / the whole network). Result: **when the regime changes, the ranking among methods is not consistent**. This means CL benchmark results depend strongly on the fine-tuning configuration, and for an agent builder it implies that "which layers to make trainable" is decisive for the catastrophic forgetting trade-off.

## Progression
- **next** [Continual Fine-Tuning of Large Language Models via Program Memory](260513_Paper_Continual_Fine_Tuning_LLMs_Program_Memory.md) · 260513
- **next** [When Does Continual Learning Require Learning](260708_Paper_When_Does_Continual_Learning_Require_Learning.md) · 260708 — generalizes past fine-tuning: the environmental change pattern, not the training regime, is the discriminating variable
- **peer** [Learning to Fine-tune Foundation Models under Resource Limitations](260712_Paper_Learning_To_Fine_Tune_Foundation_Models_Under_Resource_Limitations.md) · 260712
- **see also** [Code2LoRA: Hypernetwork-Generated Adapters for Code Language Models under Software Evolution](260605_Paper_Code2LoRA_Hypernetwork_Generated_Adapters_Code_Language_Models_Software_Evolution.md) · 260605
