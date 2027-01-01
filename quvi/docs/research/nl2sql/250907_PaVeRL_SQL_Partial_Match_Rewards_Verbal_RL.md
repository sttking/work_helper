# PaVeRL-SQL: Text-to-SQL via Partial-Match Rewards and Verbal Reinforcement Learning

**Source** arXiv · 2025-09-07 · [original](https://arxiv.org/abs/2509.07159) · Heng Hao, Wenjun Hu, Oxana Verkholyak, Davoud Ataee Tarzanagh, Baruch Gutow, Sima Didari, Masoud Faraki, Hankyu Moon, Seungjai Min
**Difficulty** L2 · **Verdict** CORE

## Abstract

Proposes a dual-pipeline framework that combines **Partial-Match Rewards** and **Verbal Reinforcement Learning** in Text-to-SQL RL training. **Between [Reasoning-SQL(250329)](250329_Reasoning_SQL_RL_With_Partial_Rewards.md)'s SQL-structure-based partial reward and [Arctic-Text2SQL-R1(250522)](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md)'s simple binary reward, the middle ground of evaluating the execution result itself fractionally had not been explored.** The **CoT RL pipeline** does GRPO training on an OmniSQL-7B base with fractional execution accuracy as the reward, while the **Verbal RL pipeline** selects the optimal SQL via the LLM's self-evaluation (group self-evaluation) without gradients. By introducing a 2-stage training schedule and mixed SQL dialect training, it achieves a **+7.4% improvement over SOTA** (37.0% EX) on Spider 2.0-SQLite, **69.3%** on BIRD dev (majority voting), and **86.6%** on Spider dev. In particular, mixed dialect training yields a **3x performance gain** on low-resource dialects (MariaDB/MySQL).

## Progression
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522
- **prev** [Reward-SQL: Boosting Text-to-SQL via Stepwise Reasoning and Process-Supervised Rewards](250504_Reward_SQL_Process_Supervised_Rewards_For_Text_to_SQL.md) · 250504 — reward granularity: PRM step-level supervision -> partial-match from execution results alone, no separate PRM
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304 — PaVeRL-SQL trains its CoT RL pipeline on an OmniSQL-7B base and uses it as baseline
- **next** [CAPER: Clause-Aligned Process Supervision for Text-to-SQL](260602_CAPER_Clause_Aligned_Process_Supervision_Text_to_SQL.md) · 260602 — PaVeRL partial-match reward → CAPER clause-level process reward
- **next** [MTIR-SQL: Multi-Turn Tool-Integrated Reasoning RL for Text-to-SQL](251025_MTIR_SQL_Multi_Turn_Tool_Integrated_Reasoning_RL.md) · 251025
- **next** [MARS-SQL: Multi-Agent RL Framework for Text-to-SQL](251102_MARS_SQL_Multi_Agent_RL_Framework.md) · 251102
- **next** [Arctic-Text2SQL-R2: What It Takes to Beat Frontier Models on Enterprise SQL](260527_Blog_Arctic_Text2SQL_R2_Beat_Frontier_Models_Enterprise_SQL.md) · 260527
- **next** [AGRO-SQL: Agentic GRPO with High-Fidelity Data Synthesis](251229_AGRO_SQL_Agentic_GRPO_With_Data_Synthesis.md) · 251229 — NL-11: PaVeRL fractional reward vs AGRO sparse 0/1 agentic GRPO (PaVeRL differentiation table)
- **next** [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125 — NL-11: single-turn partial-match -> multi-turn RL with 6 composite rewards
- **next** [SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation](250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md) · 250923 — Spider 2.0-Lite benchmark chain: 37.0 (Verbal RL sampling) -> 40.04 (schema-connectivity, no RL/sampling)
