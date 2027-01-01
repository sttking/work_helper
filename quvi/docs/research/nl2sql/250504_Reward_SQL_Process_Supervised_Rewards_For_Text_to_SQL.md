# Reward-SQL: Boosting Text-to-SQL via Stepwise Reasoning and Process-Supervised Rewards

**Source** arXiv · 2025-05-04 · [original](https://arxiv.org/abs/2505.04671) · Yuxin Zhang, Meihao Fan, Ju Fan, Mingyang Yi, Yuyu Luo, Jian Tan, Guoliang Li (Tsinghua University, Renmin University of China)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper proposes a framework that systematically introduces a **Process Reward Model (PRM)** into Text-to-SQL to supervise the quality of stepwise reasoning.
**Going beyond [Reasoning-SQL(250329)](250329_Reasoning_SQL_RL_With_Partial_Rewards.md), which designed an outcome-level dense signal with 5 partial rewards, this work assigns process-level rewards via a PRM at every Chain-of-CTEs step, achieving 70.3% on BIRD dev.**
With a "cold start → PRM supervision" strategy, it first initializes stepwise reasoning in the **Chain-of-CTEs (CoCTE)** format via SFT, then applies the PRM through four integration strategies (Rejection Sampling, DPO, GRPO, Best-of-N). By using the PRM simultaneously as GRPO's online training signal and for inference-time Best-of-N selection, it achieves **68.9% on BIRD dev with Qwen2.5-Coder-7B**. With schema filtering applied, it improves further to **70.3%**, a **+13.1%** performance gain over prior RL methods that do not use a PRM.

## Progression
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224 — Reward-SQL differentiation row: Alpha-SQL inference-time MCTS with no parameter change vs PRM used for both GRPO training and Best-of-N inference (MCTS reused for PRM label generation)
- **next** [SQL-ASTRA: Alleviating Sparse Feedback in Agentic SQL via Column-Set Matching and Trajectory Aggregation](260317_SQL_ASTRA_Alleviating_Sparse_Feedback_Agentic_SQL.md) · 260317
- **next** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907 — reward granularity: PRM step-level supervision -> partial-match from execution results alone, no separate PRM
- **next** [Graph-Reward-SQL: Execution-Free RL via Graph Matching and Stepwise Reward](250512_Graph_Reward_SQL_Execution_Free_RL_Via_Graph_Matching.md) · 250512 — 8 days apart, same CTE-step densification: learned PRM over Monte-Carlo-labeled execution outcomes vs execution-free ROT graph matching (StepRTM); Graph-Reward-SQL benchmarks directly against a 'Reward-SQL baseline' in its GRPO table
- **next** [Beyond Query-Level Comparison: Fine-Grained Reinforcement Learning for Text-to-SQL with Automated Interpretable Critiques](251127_Beyond_Query_Level_Fine_Grained_RL.md) · 251127 — RuCo-C's differentiation table names Reward-SQL as the PRM-training-data camp it replaces with auto-generated rubric critique
- **peer** [Progress-SQL: Improving Reinforcement Learning for Text-to-SQL via Progressive Rewards](260605_Progress_SQL_Improving_RL_For_Text_To_SQL_Via_Progressive_Rewards.md) · 260605 · [SPOC-SQL: Stage-wise Preference Optimization for Controllable Text-to-SQL](260824_Paper_SPOC_SQL_Stage_Wise_Preference_Optimization_For_Controllable_Text_To_SQL.md) · 260824
