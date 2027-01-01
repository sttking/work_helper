# RPRA: Predicting an LLM-Judge for Efficient but Performant Inference

**Source** arXiv preprint · 2026-04-14 · [original](https://arxiv.org/abs/2604.12634) · Dylan R. Ashley, Gaël Le Lan, Changsheng Zhao, Naina Dhingra, Zhipeng Cai, Ernie Chang, Mingchen Zhuge, Yangyang Shi, Vikas Chandra, **Jürgen Schmidhuber** — **Meta Platforms** (Menlo Park), with IDSIA/USI/SUPSI (Lugano) and KAUST affiliations
**Difficulty** L2 · **Verdict** CORE
> ⛔ **No routing system is built or measured.** The paper is explicitly *"a feasibility study"*, and the authors state that *"evaluating complete routing systems that leverage these predictions to optimize cost-quality trade-offs in practice remains future work."* There are **no end-to-end cost or savings numbers**. Everything measured is *prediction accuracy* — whether a model can guess its own judge score — not whether acting on that guess saves anything.

## Abstract
The core challenge of efficient LLM inference is for a small model to recognize the limits of its own capability. RPRA (Reason-Predict-Reason-Answer/Act) proposes a paradigm in which, before generating a response, the model pre-predicts the score ("great", "ok", "bad") that an external LLM judge would assign to that response. Evaluating three approaches — zero-shot prediction, in-context report card, and fine-tuning — across 11 models (0.9B–Scout), the in-context report card achieves up to a 55% and fine-tuning up to a 52% improvement in prediction accuracy.

## Progression
"FrugalGPT" (230509) proposed cost reduction via LLM cascades and model selection, and [「RouteLLM」(240626)](../agent_engineering/240626_RouteLLM_Learning_To_Route_LLMs_Preference_Data.md) automated model selection with a learned router based on preference data. RPRA shifts the perspective on routing — rather than an external router, it proposes self-assessment-based routing in which **the model itself pre-predicts the evaluation an external LLM judge would give**, recognizing its own limits and asking a larger model for help when it lacks the capability.

- **prev** [FrugalGPT: How to Use Large Language Models While Reducing Cost and Improving Performance](../agent_engineering/230509_FrugalGPT_How_To_Use_LLMs_Reducing_Cost.md) · 230509
- **prev** [RouteLLM: Learning to Route LLMs with Preference Data](../agent_engineering/240626_RouteLLM_Learning_To_Route_LLMs_Preference_Data.md) · 240626
- **next** [Two Calls, Two Moments, and the Vote-Accuracy Curve of Repeated LLM Inference](260505_Two_Calls_Two_Moments_Vote_Accuracy_Curve_Repeated_LLM_Inference.md) · 260505
- **next** [VERDI: Single-Call Confidence Estimation for Verification-Based LLM Judges via Decomposed Inference](260511_Paper_VERDI_Single_Call_Confidence_Estimation_Verification_Based_LLM_Judges.md) · 260511
- **rival** [Building a 100x Cheaper Trace Judge with Fireworks](260615_Blog_Building_A_100x_Cheaper_Trace_Judge_With_Fireworks.md) · 260615 — Predicting judge scores / escalation vs distilling the judge itself
