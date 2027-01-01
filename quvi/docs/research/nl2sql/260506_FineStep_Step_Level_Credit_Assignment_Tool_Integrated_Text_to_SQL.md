# Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL

**Source** arXiv preprint · 2026-05-06 · [original](https://arxiv.org/abs/2605.04719) · Yaxun Dai, Baolin Sun, Junying Wang, Pengfei Wang, Yingqi Gao, Xuemei Dong, Mengdie Chu, Xiang Qi, Pingfu Chao (Soochow University; **Ant Digital Technologies, Ant Group**; USTC School of Management)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Tool-integrated Text-to-SQL frames SQL generation as a sequential decision-making process interleaved with tool execution, but existing RL training uses only the final outcome reward and therefore carries a **credit assignment problem**: the quality of intermediate steps is not distinguished within the same outcome. This paper proposes FineStep, which combines (1) a process reward that compensates for signal sparsity, (2) step-level credit assignment that estimates each step's contribution within a trajectory, and (3) step-level advantage-based policy optimization. On the BIRD benchmark it achieves SOTA at the 4B scale with a +3.25%p EX improvement over GRPO. This is a case that explicitly addresses the limits of outcome-only reward in tool-calling agents and presents a way to design a dense reward signal for each tool-call step.

## Progression
- **prev** [TRUST-SQL: Tool-Integrated Multi-Turn Reinforcement Learning for Text-to-SQL over Unknown Schemas](260317_TRUST_SQL_Tool_Integrated_Multi_Turn_RL_Text_to_SQL.md) · 260317
- **prev** [ReViSQL: Achieving Human-Level Text-to-SQL](260320_ReViSQL_Achieving_Human_Level_Text_to_SQL.md) · 260320
- **prev** [R$^3$-SQL: Ranking Reward and Resampling for Text-to-SQL](260428_R3_SQL_Ranking_Reward_Resampling_Text_To_SQL.md) · 260428
- **prev** [FINER-SQL: Boosting Small Language Models for Text-to-SQL](260505_FINER_SQL_Boosting_Small_Language_Models_Text_to_SQL.md) · 260505
- **rival** [SERL-SQL: Selective Hindsight Distillation for Text-to-SQL Reinforcement Agentic Learning](260801_Paper_SERL_SQL_Selective_Hindsight_Distillation_For_Text_To_SQL_Reinforcement_Agentic_Learning.md) · 260801 — hindsight relabeling vs per-step contribution estimation for SQL credit assignment
- **peer** [SQL-ASTRA: Alleviating Sparse Feedback in Agentic SQL via Column-Set Matching and Trajectory Aggregation](260317_SQL_ASTRA_Alleviating_Sparse_Feedback_Agentic_SQL.md) · 260317 · [ACE-SQL: Adaptive Co-Optimization via Empirical Credit Assignment for Text-to-SQL](260604_Paper_ACE_SQL_Adaptive_Co_Optimization_Empirical_Credit_Assignment_Text_To_SQL.md) · 260604 · [Progress-SQL: Improving Reinforcement Learning for Text-to-SQL via Progressive Rewards](260605_Progress_SQL_Improving_RL_For_Text_To_SQL_Via_Progressive_Rewards.md) · 260605 · [SQLConductor: Search-to-Policy Learning for Step-wise Text-to-SQL Orchestration](260622_Paper_SQLConductor_Search_To_Policy_Learning_For_Step_Wise_Text_To_SQL_Orchestration.md) · 260622 · [SPOC-SQL: Stage-wise Preference Optimization for Controllable Text-to-SQL](260824_Paper_SPOC_SQL_Stage_Wise_Preference_Optimization_For_Controllable_Text_To_SQL.md) · 260824
- **see also** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
