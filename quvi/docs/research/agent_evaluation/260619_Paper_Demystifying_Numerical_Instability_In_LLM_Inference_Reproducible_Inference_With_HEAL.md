# Demystifying Numerical Instability in LLM Inference: Achieving Reproducible Inference for Mission-Critical Tasks with HEAL

**Source** arXiv preprint · 2026-06-19 · [original](https://arxiv.org/abs/2606.21023) · Zhenting Zhu, Lucas Thai, Shan Yu, Yicheng Liu, Harry Xu, Junyi Shu — **UCLA**; Yifan Qiao — **UC Berkeley**; Chenxi Wang — **University of Chinese Academy of Sciences**
**Difficulty** L3 · **Verdict** CORE

## Abstract
Mission-critical domains like finance, medicine, and law try to make LLM outputs deterministic by using greedy decoding (temperature=0), but when inference runs at 16-bit precision, **the same request yields different tokens on different GPUs**. This paper pins the root cause of this inconsistency on the truncation error at the downcast moment that happens at kernel boundaries — the accumulator is FP32, but when it is truncated to BF16/FP16 at the kernel boundary, rounding diverges across GPU architectures, and that minute difference is amplified into a different token choice through decoding. A full FP32 pipeline solves this but sacrifices efficiency and memory. HEAL (**H**ybrid **E**rror **AL**leviation) applies INT16 quantization to the Q·K·V tensors to preserve numerical stability without growing the KV cache footprint, and synthesizes high-precision matrix multiplication on 16-bit Tensor Cores via algebraic error compensation. As a result, it achieves the same reproducibility as the FP32 baseline on downstream tasks while reducing performance overhead by up to **7.1x**. The authors also propose **MCR-Bench**, a benchmark for evaluating reproducibility on mission-critical tasks.

## Progression
- **next** [The Integer Alibi: Localizing Cross-Kernel Divergence in INT8-Quantized LLM Inference](260813_Paper_The_Integer_Alibi_Localizing_Cross_Kernel_Divergence_In_INT8_Quantized_LLM_Inference.md) · 260813 — HEAL pins divergence to FP32-to-BF16 downcast rounding; this shows it survives exact integer arithmetic
- **rival** [MarginGate: Sparse Margin-Triggered Verification for Batch-Invariant LLM Inference](260528_MarginGate_Sparse_Margin_Triggered_Verification_Batch_Invariant_Inference.md) · 260528 — Same-hardware batch invariance vs HEAL's cross-hardware truncation axis
- **see also** [Defeating Nondeterminism in LLM Inference](250910_defeating_nondeterminism_llm_inference.md) · 250910
