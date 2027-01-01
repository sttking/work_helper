# SERL-SQL: Selective Hindsight Distillation for Text-to-SQL Reinforcement Agentic Learning

**Source** arXiv preprint · 2026-08-01 · [original](https://arxiv.org/abs/2608.00485) · Tao Liu, Tao Feng, Xiangheng Li, Jinwang Song, Yifan Li, Xiaoqing Cheng, Dixuan Zhang, Siquan Li, Lin Lan, Hongying Zan, Kunli Zhang, Chao Wu (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The teacher's construction, the masking rule, and the ablation decomposition below are reconstructed from the abstract and are unverified.

## Abstract

Multi-turn Text-to-SQL agents increasingly train on execution feedback, but almost all of them use execution correctness as a **trajectory-level** reward — which says the run failed without saying *which SQL decision* failed. **SERL-SQL** samples on-policy SQL interaction trajectories and introduces a **training-only teacher** that re-scores the student's actions *with execution feedback already in hand* (hindsight). The teacher–student **likelihood gap** is then converted into **bounded, masked weights** that reweight GRPO advantages **only on SQL and tool-action tokens**. The design keeps the task reward as the optimization direction while execution hindsight supplies localized credit. Reported: **76.56%** execution accuracy on BIRD-Dev and **89.92%** on Spider-Test; the reward-based candidate selection **approaches the oracle Best-of-N upper bound** and consistently beats consistency-based (majority-vote) selection.

## Progression
- **prev** [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125 — same interleaved execution-feedback loop, credited unit moved to token spans
- **next** [SPOC-SQL: Stage-wise Preference Optimization for Controllable Text-to-SQL](260824_Paper_SPOC_SQL_Stage_Wise_Preference_Optimization_For_Controllable_Text_To_SQL.md) · 260824
- **rival** [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506 — hindsight relabeling vs per-step contribution estimation for SQL credit assignment
- **peer** [ACE-SQL: Adaptive Co-Optimization via Empirical Credit Assignment for Text-to-SQL](260604_Paper_ACE_SQL_Adaptive_Co_Optimization_Empirical_Credit_Assignment_Text_To_SQL.md) · 260604 · [SQL-ASTRA: Alleviating Sparse Feedback in Agentic SQL via Column-Set Matching and Trajectory Aggregation](260317_SQL_ASTRA_Alleviating_Sparse_Feedback_Agentic_SQL.md) · 260317
