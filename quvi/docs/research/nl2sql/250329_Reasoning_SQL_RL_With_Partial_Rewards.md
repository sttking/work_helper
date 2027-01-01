# Reasoning-SQL: Reinforcement Learning with SQL Tailored Partial Rewards for Reasoning-Enhanced Text-to-SQL

**Source** arXiv · 2025-03-29 · [original](https://arxiv.org/abs/2503.23157) · Mohammadreza Pourreza, Shayan Talaei (Stanford University), Ruoxi Sun (Google DeepMind), Xingchen Wan, Hailong Li, Sercan Ö. Arik (Google Cloud), Azalia Mirhoseini, Amin Saberi (Stanford University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Applies reinforcement learning to Text-to-SQL, but instead of plain execution accuracy (binary reward), it introduces **partial rewards tailored to the SQL task**. Five rewards — schema-linking, AI feedback, n-gram similarity, syntax check, and execution — are combined and trained with GRPO. A **14B-parameter model** surpasses commercial systems such as o3-mini and Gemini-1.5-Pro on BIRD, and when combined with the CHASE-SQL pipeline reaches **BIRD test 72.78%** at **93% lower cost**.

## Progression
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224
- **prev** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
- **next** [Reward-SQL: Boosting Text-to-SQL via Stepwise Reasoning and Process-Supervised Rewards](250504_Reward_SQL_Process_Supervised_Rewards_For_Text_to_SQL.md) · 250504
- **next** [Graph-Reward-SQL: Execution-Free RL via Graph Matching and Stepwise Reward](250512_Graph_Reward_SQL_Execution_Free_RL_Via_Graph_Matching.md) · 250512
- **next** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522
- **next** [Schema-R1: A Reasoning Training Approach for Schema Linking](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) · 250613
- **next** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907
- **next** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — internal scaling only (RL training) -> RL as the starting point of a 3-dimension orchestration
- **next** [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125 — SQL-Trail differentiates against Reasoning-SQL by name (single-turn SQL-specific partial rewards vs multi-turn interleaved feedback)
- **next** [Beyond Query-Level Comparison: Fine-Grained Reinforcement Learning for Text-to-SQL with Automated Interpretable Critiques](251127_Beyond_Query_Level_Fine_Grained_RL.md) · 251127 — RuCo-C names Reasoning-SQL's manually designed partial rewards as the thing its auto-generated rubric replaces
- **next** [MARS-SQL: Multi-Agent RL Framework for Text-to-SQL](251102_MARS_SQL_Multi_Agent_RL_Framework.md) · 251102 — MARS-SQL benchmarks against Reasoning-SQL 14B by name (72.29 -> 77.84, multi-agent RL over single-model partial reward)
- **next** [SQL-ASTRA: Alleviating Sparse Feedback in Agentic SQL via Column-Set Matching and Trajectory Aggregation](260317_SQL_ASTRA_Alleviating_Sparse_Feedback_Agentic_SQL.md) · 260317 — SQL-ASTRA names Reasoning-SQL's single-turn GRPO as the credit-assignment baseline it extends to multi-turn 2-tier dense reward
- **next** [A Multi-agent Text2SQL Framework using SLMs and Execution Feedback (MATS)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md) · 251221
- **next** [BAR-SQL: Boundary-Aware NL2SQL](260115_BAR_SQL_Boundary_Aware_NL2SQL.md) · 260115
- **next** [RoboPhD: Self-Improving Text-to-SQL Through Autonomous Agent Evolution](260103_RoboPhD_Self_Improving_Text_to_SQL_Through_Autonomous_Agent_Evolution.md) · 260103
- **next** [ReEx-SQL: Reasoning with Execution-Aware RL for Text-to-SQL](250512_ReEx_SQL_Execution_Aware_RL_For_Text_to_SQL.md) · 250512 — ReEx's Abstract names Reasoning-SQL's 5 post-hoc partial rewards as the camp it displaces by moving execution inside the decode
- **peer** [Arctic-Text2SQL-R2: What It Takes to Beat Frontier Models on Enterprise SQL](260527_Blog_Arctic_Text2SQL_R2_Beat_Frontier_Models_Enterprise_SQL.md) · 260527 · [Progress-SQL: Improving Reinforcement Learning for Text-to-SQL via Progressive Rewards](260605_Progress_SQL_Improving_RL_For_Text_To_SQL_Via_Progressive_Rewards.md) · 260605
