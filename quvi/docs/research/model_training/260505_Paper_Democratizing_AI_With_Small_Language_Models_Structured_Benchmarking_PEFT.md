# Democratizing AI with Small Language Models: Structured Benchmarking and Parameter-Efficient Fine-Tuning for Local Deployment

**Source** arXiv preprint · 2026-05-05 · [original](https://arxiv.org/abs/2607.16202) · Daniel Cersosimo
**Difficulty** L2 · **Verdict** KEEP

## Abstract
The framing claim is that **AI democratization is not primarily about matching frontier-scale generality** but about "whether capable models can be **selected, audited, and specialized** under hardware and governance constraints that ordinary institutions can actually satisfy." The study is a controlled evaluation of **nine open-weight models between 135M and 3B parameters** on a **1,085-example, 16-topic multiple-choice benchmark** designed for structured local deployment, emphasizing **symbolic precision, constrained formatting, extraction, and short-horizon semantic decision-making** under a strict one-letter output protocol. A shared PEFT pipeline then adapts a subset using **4-bit NF4 quantization with DoRA/LoRA-style adapters on an NVIDIA L4-class budget**. Base results: **Qwen Coder 3B leads at 75.67% strict accuracy**, then Qwen2.5 1.5B (67.10%), Qwen3.5 2B (64.98%), Granite 3.3 2B (64.61%). On a **108-example held-out fine-tuning split**, adaptation improves **Qwen Coder 3B by +26.85 points**, SmolLM2 1.7B by +25.92, Qwen2.5 1.5B by +19.44, SmolLM2 360M by +10.18, SmolLM2 135M by +5.55. Across ranking, topic heterogeneity, difficulty strata, failure composition, efficiency frontiers, and topic-conditioned transfer, the recurring conclusion is that **a disciplined workflow of benchmark construction, cross-model evaluation, and low-cost specialization already makes a subset of sub-3B models viable as local experts for structured niche workloads**.

## Progression
