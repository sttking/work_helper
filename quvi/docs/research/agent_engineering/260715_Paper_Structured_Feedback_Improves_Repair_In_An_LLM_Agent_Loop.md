# Structured Feedback Improves Repair in an LLM Agent Loop

**Source** arXiv preprint · 2026-07-15 · [original](https://arxiv.org/abs/2607.14167) · Jaideep Ray, Ankit Goyal — both **Independent Researcher** (stated on the paper, absent from the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP

## Abstract
LLM agents retry after external validation rejects a candidate, but **the interface between validation and the next model call remains underspecified**. **VeriHarness** is a **code-controlled agent loop** in which models generate candidates while **external validators control acceptance, budgets and traces** — an inversion that isolates feedback format as the single variable. It compares **raw diagnostics** against feedback identifying **(1) the failure location, (2) the observed value, and (3) admissible alternatives**. Across **50 paired TextWorld games under a four-call cap**, feedback containing all three fields raises terminal success from **14/50 → 36/50 for Qwen2.5-Coder-14B (+44pp)** and **8/50 → 29/50 for Llama-3.1-8B (+42pp)**. Ablations locate **most of the gain in the admissible alternatives**: feedback with only location and observed value stays near the raw-diagnostic baseline. Presenting the complete repair information **in prose instead of a keyed JSON record yields nearly the same success**, providing **no evidence that JSON syntax itself improves repair**. The ordering persists across the tested call budgets and one sampled-decoding setting.

## Progression
- **peer** [Don't Blindly Trust It: How Unreliable Feedback Breaks Tool-Using LLM Agents](260619_Paper_Dont_Blindly_Trust_It_How_Unreliable_Feedback_Breaks_Tool_Using_LLM_Agents.md) · 260619 · [Looping Is Not Reliability: State-Bound Evidence and Typed Revision Contracts for Agentic Code Repair](260727_Paper_Looping_Is_Not_Reliability_State_Bound_Evidence_Typed_Revision_Contracts.md) · 260727
