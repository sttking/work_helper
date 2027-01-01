# MarginGate: Sparse Margin-Triggered Verification for Batch-Invariant LLM Inference

**Source** arXiv preprint · 2026-05-28 · [original](https://arxiv.org/abs/2605.30218) · Kexin Chu, Wei Zhang (**University of Connecticut**); Yang Zhou (**UC Davis**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Temperature-zero BF16 LLM inference is often regarded as reproducible, yet the same request yields different tokens when decoded alone versus inside a larger batch. Existing solutions use batch-invariant operators or LLM-42-style per-token verification, but they always pay a cost even when most steps are stable. This paper asks whether verification can be applied **only to tokens that actually flip**. Across five models, batch-induced token flips are very sparse — on MATH500, Llama-3.1-8B flips at only 0.48% of synchronous decode steps, and all tested models stay in the 0.3~1.3% range on MATH500·GSM8K·HumanEval. K/V perturbation stays flat right up to the flip, whereas a low top-1/top-2 logit margin exposes much of the flip risk. MarginGate turns this observation into a verifier policy — it keeps BF16 decoding at high-margin steps, verifies only low-margin steps, and recovers confirmed mismatches by replacing the current K/V column. It calibrates on MATH500 and evaluates by transferring to GSM8K·SharedGPT·HumanEval.

## Progression
- **prev** [Defeating Nondeterminism in LLM Inference](250910_defeating_nondeterminism_llm_inference.md) · 250910 — Background on batch-invariant ops
- **rival** [Demystifying Numerical Instability in LLM Inference: Achieving Reproducible Inference for Mission-Critical Tasks with HEAL](260619_Paper_Demystifying_Numerical_Instability_In_LLM_Inference_Reproducible_Inference_With_HEAL.md) · 260619 — Same-hardware batch invariance vs HEAL's cross-hardware truncation axis
- **theoretical_motivation** [The Integer Alibi: Localizing Cross-Kernel Divergence in INT8-Quantized LLM Inference](260813_Paper_The_Integer_Alibi_Localizing_Cross_Kernel_Divergence_In_INT8_Quantized_LLM_Inference.md) · 260813
