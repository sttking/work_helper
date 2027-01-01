# Evaluating LLMs on Conversational Text-to-SQL under Chain Ambiguity and Intent Drift

**Source** EMNLP 2026 · 2026-08-30 · [original](https://arxiv.org/abs/2608.29543) · Yujia Liu, Jiayan Lin, Zijin Hong, Zheng Yuan, Shengyuan Chen, Hao Chen, Qinggang Zhang, Xiao Huang, Feiran Huang (Jinan University · The Hong Kong Polytechnic University · City University of Macau · Jilin University · Beihang University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Conversational text-to-SQL benchmarks score execution accuracy turn by turn and therefore never measure what a multi-turn session actually fails on: how the user's intent unfolds and shifts. TIDE-Bench isolates two recurring patterns. **Chain ambiguity** is an underspecified question that triggers layered clarification with conditional dependencies between the clarifying turns. **Intent drift** is the user retracting and replacing an element they had already committed to earlier in the session. The benchmark is built on 514 anchor SQLs from BIRD, expanded through a paired factorial design into 1,542 samples, and adds dedicated metrics for chain identification and for drift recognition and resolution alongside execution accuracy. Evaluating 12 advanced LLMs surfaces three findings: a chain identification bottleneck that does not improve with more clarification turns, a wide gap between recognizing that drift occurred and resolving it correctly, and overlapping failure modes when chain and drift are activated together. Code is released.

