# TRUST-SQL: Tool-Integrated Multi-Turn Reinforcement Learning for Text-to-SQL over Unknown Schemas

**Source** arXiv · 2026-03-17 · [original](https://arxiv.org/abs/2603.16448) · Ai Jian (Beijing University of Posts and Telecommunications), Xiaoyun Zhang (Institute of Computing Technology, CAS; UCAS), Wanrou Du (BUPT), Jingqing Ruan (Meituan), Jiangbo Pei (BUPT), Weipeng Zhang (Meituan), Ke Zeng (Meituan), Xunliang Cai (Meituan)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**A progression connecting [MTSQL-R1 (251012)](251012_MTSQL_R1_Multi_Turn_Text_to_SQL_Via_Agentic_Training.md)'s multi-turn MDP formalization and [MARS-SQL (251102)](251102_MARS_SQL_Multi_Agent_RL_Framework.md)'s 3-agent division-of-labor RL: it assumes even the schema information is unknown to generalize to a POMDP, and separates exploration/execution credit with Dual-Track GRPO.**

Existing Text-to-SQL research relies on the Full Schema Assumption that the entire schema is provided in advance, but in real enterprise environments — with hundreds of tables and a large amount of noisy metadata — this assumption does not hold. TRUST-SQL defines this problem as the **Unknown Schema** scenario and formalizes it as a POMDP in which the agent actively explores and verifies only the relevant subset of the schema. The key contribution is the **Dual-Track GRPO** strategy, which applies a token-level masked advantage to separate the credit assignment of the exploration reward and the execution reward. On 4B/8B models it achieves an average absolute improvement of **30.6%/16.6%** respectively over the base model, performing on par with or above baselines that rely on schema prefilling.

## Progression
- **prev** [MTSQL-R1: Towards Long-Horizon Multi-Turn Text-to-SQL via Agentic Training](251012_MTSQL_R1_Multi_Turn_Text_to_SQL_Via_Agentic_Training.md) · 251012
- **prev** [MARS-SQL: Multi-Agent RL Framework for Text-to-SQL](251102_MARS_SQL_Multi_Agent_RL_Framework.md) · 251102
- **prev** [MTIR-SQL: Multi-Turn Tool-Integrated Reasoning RL for Text-to-SQL](251025_MTIR_SQL_Multi_Turn_Tool_Integrated_Reasoning_RL.md) · 251025
- **prev** [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125
- **prev** [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211
- **prev** [Beyond Static Pipelines: Learning Dynamic Workflows for Text-to-SQL (SquRL)](260217_Beyond_Static_Pipelines_SquRL.md) · 260217
- **next** [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506
- **next** [BIRD-RL: Scaling Agentic Reinforcement Learning over Stateful Data-Centric Environments](261021_Paper_BIRD_RL_Scaling_Agentic_Reinforcement_Learning_Over_Stateful_Data_Centric_Environments.md) · 261021 — tool-integrated multi-turn RL against a read-only database; BIRD-RL makes the database a mutable, stateful RL environment and solves per-rollout isolation
- **peer** [LLM NL2SQL Robustness: Surface Noise vs. Linguistic Variation in Traditional and Agentic Settings](260317_NL2SQL_Robustness_Surface_Noise_Vs_Linguistic_Variation.md) · 260317
