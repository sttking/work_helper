# Scaling Retrieval-Augmented Reasoning with Parallel Search and Explicit Merging

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.13534) · Jiabei Liu, Wenyu Mao, Junfei Tan, Jiancan Wu, Xiang Wang (**USTC**) · Chunxu Shen, Lingling Yi (**WeChat Technical Architecture Department, Tencent**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Deep search agents augment LLMs by bringing external knowledge into multi-step reasoning. However, existing methods send a **single query** to retrieval at each reasoning step, which limits information coverage and accumulates noise, lowering the retrieval signal-to-noise ratio (SNR). This paper's MultiSearch (a) **fires multiple queries in parallel** from multiple perspectives at each step, (b) consolidates the results via **explicit merging**, and (c) jointly optimizes both behaviors with an RL framework built on a multi-process reward design. Across 7 benchmarks, it improves both SNR and reasoning accuracy over the baseline.

⚠️ **"Multiple queries" means exactly three**, and the retrieval depth is also three: "Both the number of queries and retrieved documents are set to **3**." The sensitivity analysis shows this is a tuned optimum, not a scaling knob — see below.

## Progression
- **next** [Integrating Chain-of-Thought into Generative Retrieval: A Preliminary Study](260522_Paper_Integrating_Chain_Of_Thought_Generative_Retrieval.md) · 260522
- **next** [DOTRAG: Retrieval-Time Reasoning Along Paths](260520_Paper_DOTRAG_Retrieval_Time_Reasoning_Along_Paths.md) · 260520
