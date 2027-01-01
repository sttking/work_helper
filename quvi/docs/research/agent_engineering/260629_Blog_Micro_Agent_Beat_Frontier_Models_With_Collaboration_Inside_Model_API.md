# Micro-Agent: Beat Frontier Models with Collaboration inside Model API

**Source** vLLM · 2026-06-29 · [original](https://vllm.ai/blog/2026-06-29-micro-agent-frontier-models) · vLLM Semantic Router Team
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Micro-Agent promotes the vLLM Semantic Router from request dispatcher to capability layer: apps call one endpoint, `vllm-sr/auto`, and a bounded multi-model workflow runs behind it.
- Five collaboration loops — Confidence, Ratings, ReMoM, Fusion, Workflows — are selected per task by an auto-recipe reading difficulty, risk, contract pressure, latency and cost.
- Self-measured scores edge past frontier singles (LiveCodeBench 92.6, GPQA-D 96.0, HLE 50.0), but only in closed-model-only recipes; the open/closed hybrid drops to 47.1.

## Progression
This post is the 6th installment on the vLLM Semantic Router (inference) progression line: v0.2 Athena → SAAR → 「v0.3 Themis」 → 「Beyond One Model: Fusion in vLLM Semantic Router」 → this installment (260629, the successor to Fusion). The claim-level delta is systematizing 260616 Fusion's *single* panel→judge→synthesis pattern into **five collaboration loops + a task-shaped auto-recipe**, and claiming a frontier upset on *self-measured* benchmarks (LiveCodeBench 92.6 / GPQA 96.0) rather than borrowed benchmarks (this is the delta). With the series' five nodes plus test-time-scaling adjacency being dense, and 260616 having foreshadowed this evaluation as a natural extension, it is downgraded CORE→KEEP.

- **prev** single Fusion panel->judge->synthesis systematized into 5 collaboration loops
- **prev** vLLM Semantic Router series (Themis -> Fusion -> Micro-Agent)
- **next** [Beyond a Single Model: Building Mixture-of-Models Systems with vLLM Semantic Router](260721_Blog_Beyond_A_Single_Model_Building_Mixture_Of_Models_Systems_With_Vllm_Semantic_Router.md) · 260721 — router selects collaboration patterns; here the composite itself becomes a versioned model identity
- **peer** [Making Fable Cheaper Than Opus](260713_Blog_Making_Fable_Cheaper_Than_Opus.md) · 260713
