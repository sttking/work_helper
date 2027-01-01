# VERDI: Single-Call Confidence Estimation for Verification-Based LLM Judges via Decomposed Inference

**Source** arXiv preprint · 2026-05-11 · [original](https://arxiv.org/abs/2605.11334) · Jasmine Qi, Danylo Dantsev, Muyang Sun
**Difficulty** L2 · **Verdict** CORE

## Abstract

**If [RPRA (260414)](260414_RPRA_Predicting_LLM_Judge_Efficient_Inference.md) achieved selective escalation by *predicting* external LLM-judge scores with a small model (the INF(paper)-Judge progression), this paper extracts the judge's own *internal confidence* from the reasoning trace without an additional inference call.** LLM-as-Judge systems are widely used for automatic evaluation, but practitioners lack a reliable way to decide when to trust a judge's verdict. The standard post-hoc signal, token log-probability, is not exposed by many commercial LLMs, and even when exposed it saturates above 0.999 in structured JSON output. This paper proposes **VERDI (VERification-Decomposed Inference)** — a method that extracts confidence from the reasoning trace the judge already generates, with no additional inference call. VERDI decomposes verification-style evaluation into sub-checks and derives three structural signals — (1) **Step-Verdict Alignment**, (2) **Claim-Level Margin**, (3) **Evidence Grounding Score** — combining them via Platt-scaled logistic regression. On three public benchmarks it achieves AUROC of 0.72-0.91 for GPT-4.1-mini and 0.66-0.80 for GPT-5.4-mini. On the Qwen3.5 series, where answer-token logprob is anti-calibrated (higher confidence on errors, AUROC 0.32-0.49), VERDI reaches 0.56-0.70. On a production 8-rubric system, the factual rubric AUROC is 0.73-0.88, cross-model transfer AUROC 0.66-0.69, and a 33M-parameter NLI model is shown to work as a scalable alternative to regex extraction.

## Progression
- **prev** [RPRA: Predicting an LLM-Judge for Efficient but Performant Inference](260414_RPRA_Predicting_LLM_Judge_Efficient_Inference.md) · 260414
- **see also** [Statistically Reliable LLM-Based Ranking Evaluation via Prediction-Powered Inference](260603_Paper_Statistically_Reliable_LLM_Based_Ranking_Evaluation_Via_Prediction_Powered_Inference.md) · 260603
