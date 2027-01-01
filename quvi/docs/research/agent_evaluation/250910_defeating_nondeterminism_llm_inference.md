# Defeating Nondeterminism in LLM Inference

**Source** Thinking Machines Lab · 2025-09-10 · [original](https://thinkingmachines.ai/blog/defeating-nondeterminism-in-llm-inference/) · Horace He (Thinking Machines Lab)
**Difficulty** L4 · **Verdict** CORE

## Summary
A post published by Mira Murati's Thinking Machines Lab as the first article on its research blog Connectionism. It analyzes the root cause of the nondeterminism whereby LLM inference produces different results even when set to temperature=0. Contrary to conventional wisdom, it reveals that atomic add is not the culprit; instead, the core cause is **batch-level nondeterminism, where the numerical output of GPU kernels (matmul, RMSNorm, attention) changes with batch size**. Since batch size varies dynamically with concurrent requests in production, the same input produces different results. As a solution, it open-sourced the `batch-invariant-ops` PyTorch library, achieving 100% bitwise-identical output over 1,000 runs on Qwen3-235B.

## Progression
**Cross-link of "vLLM in-production operation" · "agent-workload specialization."** This covers the flip side of 「Inside vLLM: Anatomy」's explanation of continuous/dynamic batching as a core optimization — it reveals that dynamic batching is the root cause of nondeterminism and resolves it with batch-invariant kernels. In agent workloads, deterministic inference is directly tied to the reproducibility of RL training (model_training's GRPO/DAPO reproducible training) and to production reliability (foundations' reliability-nines concept).

- **next** [MarginGate: Sparse Margin-Triggered Verification for Batch-Invariant LLM Inference](260528_MarginGate_Sparse_Margin_Triggered_Verification_Batch_Invariant_Inference.md) · 260528 — Background on batch-invariant ops
- **next** [The Integer Alibi: Localizing Cross-Kernel Divergence in INT8-Quantized LLM Inference](260813_Paper_The_Integer_Alibi_Localizing_Cross_Kernel_Divergence_In_INT8_Quantized_LLM_Inference.md) · 260813 — batch-invariance fixes within-implementation nondeterminism; this is cross-implementation divergence where each arm is already deterministic
- **see also** [Demystifying Numerical Instability in LLM Inference: Achieving Reproducible Inference for Mission-Critical Tasks with HEAL](260619_Paper_Demystifying_Numerical_Instability_In_LLM_Inference_Reproducible_Inference_With_HEAL.md) · 260619
