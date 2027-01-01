# Statistically Reliable LLM-Based Ranking Evaluation via Prediction-Powered Inference

**Source** arXiv preprint · 2026-06-03 · [original](https://arxiv.org/abs/2606.05308) · Abhishek Divekar (**Amazon**)
**Difficulty** L3 · **Verdict** CORE
---

## Abstract

When measuring ranking quality (Precision@K, etc.) with an LLM judge, you can cheaply obtain large amounts of LLM labels, but the judge's error *biases* the estimate. This paper's PRECISE extends Prediction-Powered Inference (PPI) to ranking evaluation metrics, producing a **bias-corrected** estimate that combines a *small human-labeled set* with a *large LLM-judged set*. The key property of PPI is that it is **provably unbiased** regardless of the LLM judge's error profile. To apply PPI to a hierarchical metric (Precision@K) where annotation is per-document but the metric is per-query, the authors directly designed an estimator that reduces the output-space computation from O(2^|C|) to O(2^K). On the ESCI benchmark, augmenting 30 human annotations with Claude 3 Sonnet judgments reduced the standard error of the Precision@4 estimate from 4.45 → 3.50, a 21% reduction. In a production system, just 100 human labels + 2 hours of domain-expert annotation correctly identified the best of three system variants, and an A/B test confirmed that ranking with a +407 bps increase in daily revenue.

---

## Progression
- **rival** [Stop Evaluating Models Like It's the 50s](260712_Blog_Stop_Evaluating_Models_Like_Its_The_50s_Psychometrics_IRT.md) · 260712 — both replace point-accuracy with statistically-grounded ability estimates + confidence intervals; PPI over judge labels vs latent-ability IRT over the response matrix
- **peer** [When Can You Ship on Offline Evals Alone?](261119_Blog_When_Can_You_Ship_On_Offline_Evals_Alone.md) · 261119
- **see also** [VERDI: Single-Call Confidence Estimation for Verification-Based LLM Judges via Decomposed Inference](260511_Paper_VERDI_Single_Call_Confidence_Estimation_Verification_Based_LLM_Judges.md) · 260511
