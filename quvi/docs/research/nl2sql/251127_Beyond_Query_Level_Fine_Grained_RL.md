# Beyond Query-Level Comparison: Fine-Grained Reinforcement Learning for Text-to-SQL with Automated Interpretable Critiques

**Source** arXiv · 2025-11-27 · [original](https://arxiv.org/abs/2511.22258) · Guifeng Wang, Yuanfeng Song, Meng Yang, Tao Zhu, Xiaoming Yin, Xing Chen (ByteDance, Beijing, China) _(the arXiv HTML build is a stub; verified from the PDF)_
**Difficulty** L3 · **Verdict** CORE

## Abstract

In Text-to-SQL evaluation, existing methods rely on manually annotated gold SQL, and during RL training they use only the binary outcome of the final execution result as the reward signal, overlooking structural/semantic errors in the intermediate reasoning process. This paper proposes **RuCo-C (Rubric-Critique-based evaluator)**, building a **fine-grained, human-free evaluation model** that automatically generates a per-query evaluation rubric and links it to interpretable critiques. After generating rubric-integrated critique responses with a multi-agent framework, it uses a **progressive exploration** strategy to dynamically adjust the densified reward during RL training and improve model performance. On the BIRD benchmark, RuCo-C achieves significant performance gains over both existing evaluation methods and RL reward methods.

## Progression
- **prev** [Graph-Reward-SQL: Execution-Free RL via Graph Matching and Stepwise Reward](250512_Graph_Reward_SQL_Execution_Free_RL_Via_Graph_Matching.md) · 250512
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329 — RuCo-C names Reasoning-SQL's manually designed partial rewards as the thing its auto-generated rubric replaces
- **prev** [Reward-SQL: Boosting Text-to-SQL via Stepwise Reasoning and Process-Supervised Rewards](250504_Reward_SQL_Process_Supervised_Rewards_For_Text_to_SQL.md) · 250504 — RuCo-C's differentiation table names Reward-SQL as the PRM-training-data camp it replaces with auto-generated rubric critique
- **next** [SQL-ASTRA: Alleviating Sparse Feedback in Agentic SQL via Column-Set Matching and Trajectory Aggregation](260317_SQL_ASTRA_Alleviating_Sparse_Feedback_Agentic_SQL.md) · 260317
