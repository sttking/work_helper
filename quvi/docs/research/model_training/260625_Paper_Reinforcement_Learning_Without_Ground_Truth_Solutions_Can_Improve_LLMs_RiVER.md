# Reinforcement Learning without Ground-Truth Solutions can Improve LLMs

**Source** arXiv preprint · 2026-06-25 · [original](https://arxiv.org/abs/2606.27369) · Yingyu Lin, Qiyue Gao, Nikki Lijing Kuang, Xunpeng Huang, Kun Zhou, Tongtong Liang, Zhewei Yao, Yi-An Ma, Yuxiong He (**Snowflake AI Research**; secondary **UC San Diego**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

RLVR-style LLM training shares the limitation that assigning a reward requires a ground-truth answer. This paper proposes **RiVER**, which trains an LLM using only a **continuous score-based signal** without any ground-truth solution. The core idea is to use execution feedback (the continuous-valued score of the execution result) as supervision, while correcting — via calibrated reward shaping — the two pathologies that arise when it is used as-is: **scale dominance** (tasks whose absolute score scale is large dominate training) and **frequency dominance** (frequently occurring score ranges dominate the signal). Trained on **12 AtCoder tasks** (score-based optimization with no optimal solution, only a score), Qwen3-8B and GLM-Z1-9B improved their **ALE rating by +142 (845→987) and +157 (805→962)** — the "8.9%" and "9.4%" figures are the reduction in the *Rank %* metric, not the rating gain. Despite training only on score-based tasks, it **transferred to the exact-solution benchmarks LiveCodeBench and USACO (+2.4% and +3.5% on average)**, whereas every raw-score baseline failed to transfer.

## Progression
- **next** [SQL-Zero: Self-Evolving Text-to-SQL](260904_Paper_SQL_Zero_Self_Evolving_Text_To_SQL.md) · 260904 — label-free RL; SQL-Zero applies it to text-to-SQL with self-play and matches a gold-trained control on BIRD
- **rival** [Graph-Reward-SQL: Execution-Free RL via Graph Matching and Stepwise Reward](../nl2sql/250512_Graph_Reward_SQL_Execution_Free_RL_Via_Graph_Matching.md) · 250512 — Execution-free (needs gold SQL) vs a label-free execution score — opposite sources of reward
