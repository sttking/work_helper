# SlideFormer: An Efficient Heterogeneous Co-Design for Fine-Tuning on a Single GPU

**Source** arXiv · 2026-03-17 · [original](https://arxiv.org/abs/2603.16428) · Ruijia Yang, Zeyi Wen (Hong Kong University of Science and Technology, Guangzhou)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**[QLoRA(230523)](230523_QLoRA_Efficient_Finetuning_Of_Quantized_LLMs.md) opened the door to single-GPU fine-tuning via 4-bit quantization, but the PEFT approach incurred unavoidable performance loss relative to full fine-tuning.** SlideFormer is a heterogeneous co-design system that realizes **full parameter fine-tuning** on a single consumer GPU (RTX 4090). It has three pillars: (1) **Asynchronous Sliding Window Engine** — treating the GPU as a layer-granular sliding window to fully overlap computation with CPU updates / multi-tier I/O, (2) **Heterogeneous Memory Management** — cutting peak memory by 50%+ via a GPU cache queue + CPU shared buffer + NVMe offloading, (3) **Fused Triton Kernels** — optimizing FlashAttention, RoPE, RMSNorm, SwiGLU, and LinearCrossEntropy to cut output-layer memory by 80%+. This enables **full fine-tuning of 123B+ models** on a single RTX 4090, with a **1.40~6.27x throughput** improvement over the baseline and support for an **8x larger batch size** and a **6x larger model**. Efficiency is reported two ways that should not be merged: measured **GPU utilization of 93.1–98.8%** (Table 1), and performance reaching **90–95% of the peak non-offloading TFLOPS** in general, rising to **>95% specifically on the AMD RX 7900XT and NVIDIA A100**. ⚠️ The 123B ceiling is set by **CPU** memory: on the 256GB consumer PC the envelope is ~90B with NVMe offload and ~24B without throughput loss; >123B needs the 1024GB server.

## Progression
- **prev** [QLoRA: Efficient Finetuning of Quantized LLMs](230523_QLoRA_Efficient_Finetuning_Of_Quantized_LLMs.md) · 230523
