# Agentar-Scale-SQL: Advancing Text-to-SQL through Orchestrated Test-Time Scaling

**Source** arXiv · 2025-09-29 · [original](https://arxiv.org/abs/2509.24403) · Pengfei Wang, Baolin Sun, Xuemei Dong, Yaxun Dai, Hongwei Yuan, Mengdie Chu, Yingqi Gao, Xiang Qi, Peng Zhang, Ying Yan (Ant Digital Technologies / Ant Group), with Soochow University, Zhejiang University
**Difficulty** L3 · **Verdict** CORE

## Abstract

Existing test-time scaling approaches in Text-to-SQL are confined to a single dimension (multiple sampling or iterative refinement) and ignore the model's internal reasoning process.
**Building on [XiYan-SQL (250707)](250707_XiYan_SQL_Multi_Generator_Framework.md), which focused on parallel candidate diversity via a multi-generator ensemble, Agentar-Scale-SQL orchestrates three scaling dimensions together — Internal · Sequential · Parallel — to reach #1 on the BIRD test leaderboard at 81.67%.**
**Agentar-Scale-SQL** orchestrates three scaling dimensions — **Internal** (RL-enhanced reasoning), **Sequential** (iterative refinement), **Parallel** (diverse candidate generation + tournament selection) — to maximize their synergy. It achieves #1 on the official leaderboard with **81.67%** execution accuracy on the BIRD test.

## Progression
- **prev** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
- **prev** [XiYan-SQL: A Novel Multi-Generator Framework for Text-to-SQL](250707_XiYan_SQL_Multi_Generator_Framework.md) · 250707
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224 — single-dimension MCTS search -> three-dimensional scaling orchestration (Agentar differentiation table)
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329 — internal scaling only (RL training) -> RL as the starting point of a 3-dimension orchestration
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — majority voting -> RL-enhanced pairwise tournament selection
- **next** [OraPlan-SQL: A Planning-Centric Framework for Complex Bilingual NL2SQL Reasoning](251027_OraPlan_SQL_Planning_Centric_Framework_Complex_Bilingual_NL2SQL.md) · 251027
- **next** [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125 — sequential scaling isolated vs Agentar internal+sequential+parallel synergy (Agentar differentiation table)
- **next** [MARS-SQL: Multi-Agent RL Framework for Text-to-SQL](251102_MARS_SQL_Multi_Agent_RL_Framework.md) · 251102 — rival remedy: agent specialization vs scaling orchestration, BIRD 77.84 vs 81.67 (MARS differentiation table)
- **next** [CORE-T: Coherent Retrieval of Tables for Text-to-SQL](260119_CORE_T_Coherent_Retrieval_Of_Tables.md) · 260119 — upstream relocation: Agentar assumes tables given, CORE-T improves the table-retrieval stage before generation
- **next** [Beyond Static Pipelines: Learning Dynamic Workflows for Text-to-SQL (SquRL)](260217_Beyond_Static_Pipelines_SquRL.md) · 260217 — fixed agent structure -> actor masking for robustness under partial actor sets
- **next** [IESR: Efficient MCTS-Based Modular Reasoning for Text-to-SQL](260205_IESR_Efficient_MCTS_Based_Modular_Reasoning.md) · 260205 — cheaper test-time scaling: MCTS + majority voting without the 3-dimension orchestration cost
- **next** [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211 — exploration-based scaling vs orchestrated scaling (Rich-Get-Richer), large Spider 2.0 lead
- **next** [SIRIUS-SQL: Anchoring Multi-Candidate Text-to-SQL in Execution Feedback](260531_SIRIUS_SQL_Anchoring_Multi_Candidate_Text_To_SQL_In_Execution_Feedback.md) · 260531 — BIRD-dev benchmark chain: two generalist-pairing configs surpass Agentar-Scale-SQL
- **next** [Arming Data Agents with Tribal Knowledge](260213_Arming_Data_Agents_With_Tribal_Knowledge.md) · 260213 — bolt-on applied on top of Agentar-Scale-SQL-32B as base, BIRD 71.2 -> 74.8 (+3.6)
- **next** [From Test-Time Scaling to Reusable Memory: Measuring Crystallization in Text-to-SQL](260807_Paper_From_Test_Time_Scaling_To_Reusable_Memory_Measuring_Crystallization_In_Text_To_SQL.md) · 260807 — scaling line: Agentar spends test-time compute, this asks what survives after the answer ships
- **next** [Beam Search, Self-Consistency, and the Limits of Inference-Time Scaling for Grammar-Constrained Text-to-SQL in Small Language Models](260826_Paper_Beam_Search_Self_Consistency_And_The_Limits_Of_Inference_Time_Scaling_For_Grammar_Constrained_Text_To_SQL.md) · 260826 — Exploration-and-scaling maximal spend case (BIRD 81.67%); this bounds budget-for-size substitution under a grammar
- **peer** [Knowing When to Stop: Predicting Execution-Consistency Convergence in Text-to-SQL](260704_Paper_Knowing_When_To_Stop_Predicting_Execution_Consistency_Convergence_Text_To_SQL.md) · 260704
