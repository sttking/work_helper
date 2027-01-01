# Beyond Text-to-SQL: Can LLMs Really Debug Enterprise ETL SQL?

**Source** arXiv · 2026-01-26 · [original](https://arxiv.org/abs/2601.18119) · Jing Ye, Yiwen Duan, Yonghong Yu, Victor Ma, Yang Gao, Xing Chen (ByteDance Inc.)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Proposes the **Squirrel Benchmark**, which evaluates **enterprise-grade SQL debugging** rather than SQL generation. In real industrial settings, SQL averages 140+ lines with complex AST structures, and generating perfect SQL in one shot is difficult. Evaluating about 30 LLMs, even the top-performing model Claude-4-Sonnet reached only 36.46% on syntax errors and 32.17% on semantic errors, and **most models fail to reach 20%**. In particular, OmniSQL — 87.6% on Spider and 64.5% on BIRD — plummets to **6.4% GM on both Squirrel splits**, demonstrating that **SQL generation and debugging are fundamentally different tasks**. It also proposes an execution-free evaluation framework and a reverse-engineering-based automated bug-injection workflow.

## Progression
- **next** [BIRD-RL: Scaling Agentic Reinforcement Learning over Stateful Data-Centric Environments](261021_Paper_BIRD_RL_Scaling_Agentic_Reinforcement_Learning_Over_Stateful_Data_Centric_Environments.md) · 261021 — SQL debugging measured as a model capability; BIRD-RL trains small models on SQL issue resolution against a live database
