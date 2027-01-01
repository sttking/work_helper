# SQL-ASTRA: Alleviating Sparse Feedback in Agentic SQL via Column-Set Matching and Trajectory Aggregation

**Source** arXiv preprint · 2026-03-17 · [original](https://arxiv.org/abs/2603.16161) · Long Li, Zhijian Zhou (equal contribution), Jiangxuan Long, Peiyang Liu, Weidi Xu, Zhe Wang, Shirui Pan\*, Chao Qu\* — Griffith University, Fudan University, HKU, Peking University, InFly, Shanghai Innovation Institute, Shanghai Academy of AI for Science
**Difficulty** L3 · **Verdict** CORE
> **Fetch note**: ar5iv truncates this paper to title+abstract only (3 KB) and `arxiv.org/html/…v1` 404s. Verified against the **PDF** (17 pages, pypdf).
>
> ⚠️ **The headline comparison needs two qualifications the document omitted.** "Outperforms SOTA Arctic-Text2SQL-R1-7B on BIRD and Spider 2.0" is true **only of the cold-start OmniSQL-7B configuration**, not of the paper's primary Qwen2.5-7B-Instruct run — which scores **64.2 BIRD vs Arctic's 67.6** and **8.8 vs 15.6** on Spider2.0-Lite. And "using identical models" means the **same base model (OmniSQL-7B)**, not merely the same parameter count.

## Abstract

**Positioned to connect the progression of [Reward-SQL (250504)](250504_Reward_SQL_Process_Supervised_Rewards_For_Text_to_SQL.md)'s PRM step-wise rewards and [Beyond Query-Level (251127)](251127_Beyond_Query_Level_Fine_Grained_RL.md)'s fine-grained reward, it handles trajectory-level credit with ATR and combines a step-level dense signal with CSMR.**

Agentic Reinforcement Learning (RL) is promising on complex tasks, but Text-to-SQL mostly remains in the single-turn paradigm. The main bottleneck is the credit assignment problem: in the traditional paradigm, reward is determined solely from the final turn's feedback, so intermediate steps are ignored and credit evaluation becomes ambiguous. To address this, the paper proposes an **Agentic SQL** framework and designs a 2-tier reward mechanism that provides trajectory-level evaluation and a dense step-level signal. First, the **Aggregated Trajectory Reward (ATR)** solves multi-turn credit assignment. It aggregates process-oriented scores using an asymmetric transition matrix to incentivize continuous improvement, and using Lyapunov stability theory it proves that ATR acts as an energy dissipation operator, guaranteeing a cycle-free policy and monotonic convergence. Second, the **Column-Set Matching Reward (CSMR)** provides an immediate step-level reward to alleviate sparsity. At each turn it executes the query and converts binary (0/1) feedback into a partial-correctness-based dense [0, 1] signal. It achieves a 5% improvement over binary-reward GRPO on BIRD (the body reports **+5.7 on BIRD and +3.7 on Spider**), and on the same base model surpasses the SOTA Arctic-Text2SQL-R1-7B on both BIRD and Spider2.0-Lite.

 was missing entirely.)_

## Progression
- **prev** [Reward-SQL: Boosting Text-to-SQL via Stepwise Reasoning and Process-Supervised Rewards](250504_Reward_SQL_Process_Supervised_Rewards_For_Text_to_SQL.md) · 250504
- **prev** [Beyond Query-Level Comparison: Fine-Grained Reinforcement Learning for Text-to-SQL with Automated Interpretable Critiques](251127_Beyond_Query_Level_Fine_Grained_RL.md) · 251127
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329 — SQL-ASTRA names Reasoning-SQL's single-turn GRPO as the credit-assignment baseline it extends to multi-turn 2-tier dense reward
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — SQL-ASTRA benchmarks against and claims to surpass Arctic-Text2SQL-R1-7B at the same model size on BIRD and Spider 2.0
- **next** [ReViSQL: Achieving Human-Level Text-to-SQL](260320_ReViSQL_Achieving_Human_Level_Text_to_SQL.md) · 260320
- **next** [Drowning in Routine: Signal Dilution in Multi-Turn Agent Training](../model_training/260620_Paper_Drowning_In_Routine_Signal_Dilution_In_Multi_Turn_Agent_Training.md) · 260620
- **peer** [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506 · [ACE-SQL: Adaptive Co-Optimization via Empirical Credit Assignment for Text-to-SQL](260604_Paper_ACE_SQL_Adaptive_Co_Optimization_Empirical_Credit_Assignment_Text_To_SQL.md) · 260604 · [SERL-SQL: Selective Hindsight Distillation for Text-to-SQL Reinforcement Agentic Learning](260801_Paper_SERL_SQL_Selective_Hindsight_Distillation_For_Text_To_SQL_Reinforcement_Agentic_Learning.md) · 260801
