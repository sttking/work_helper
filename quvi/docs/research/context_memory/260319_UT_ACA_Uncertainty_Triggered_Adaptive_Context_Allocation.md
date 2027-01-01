# UT-ACA: Uncertainty-Triggered Adaptive Context Allocation for Long-Context Inference

**Source** arXiv · 2026-03-19 · [original](https://arxiv.org/abs/2603.18446) · Lang Zhou, Shuxuan Li, Zhuohao Li, Shi Liu, Zhilin Zhao, Wei-Shi Zheng (Sun Yat-sen University, Shenzhen Loop Area Institute, Southern University of Science and Technology)
**Difficulty** L3 · **Verdict** CORE

## Abstract
A framework that addresses the inefficiency of existing approaches that use a fixed context budget in long-context inference. It dynamically adjusts the context window based on token-level uncertainty. When an uncertainty detector — which combines semantic embedding and logit margin — judges that the basis for generating the current token is insufficient, it rolls back, expands the context window, and regenerates that token. This reduces average context usage while maintaining generation quality.

## Progression
- **prev** [Long Short-Term Memory](../foundations/971115_Long_Short_Term_Memory.md) · 971115
