# Correcting Selection Bias in Sparse User Feedback for Large Language Model Quality Estimation: A Multi-Agent Hierarchical Bayesian Approach

**Source** arXiv preprint · 2026-05-12 · [original](https://arxiv.org/abs/2605.12177) · Andrea Morandi (corresponding, `amorandi@cisco.com` — **Cisco**), Mahesh Viswanathan
**Difficulty** L3 · **Verdict** CORE

## Abstract

Production LLM deployments receive feedback from a non-random subset of users — thumbs cluster at the two extremes of the satisfaction distribution, and looking only at their average yields a result that is 40-50%p off from the system's actual quality. This paper treats this as a topic·sentiment stratified **selection-bias problem** and proposes a **three-agent hierarchical Bayesian pipeline** that works without any ground-truth label for individual interactions. (1) Topic Clustering Agent: partitions the stream over text embeddings using UMAP + HDBSCAN / (2) Bias Modeling Agent: fits a two-stage hierarchical Beta-Binomial with NUTS, inferring per-topic selection rate·quality via partial pooling / (3) Synthesis Agent: takes a weighted average by true topic prevalence to output a bias-corrected aggregate posterior with credible interval, plus a drift signal for online recalibration. Validated on UltraFeedback by injecting simulated bias and comparing 5 Bayesian variants against the baseline.
