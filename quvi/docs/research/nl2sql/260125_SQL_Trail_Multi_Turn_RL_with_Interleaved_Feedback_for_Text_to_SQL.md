# SQL-Trail: Multi-Turn Reinforcement Learning with Interleaved Feedback for Text-to-SQL

**Source** arXiv · 2026-01-25 · [original](https://arxiv.org/abs/2601.17699) · Harper Hua (Stanford), Zhen Han, Zhengyuan Shen, Jeremy Lee, Patrick Guan, Qi Zhu, Sullam Jeoung, Yueyan Chen, Yunfei Bai, Shuai Wang, Vassilis Ioannidis, Huzefa Rangwala (AWS)
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLMs have greatly improved Text-to-SQL, yet on hard benchmarks like BIRD-SQL a gap between AI and human experts remains.
**Extends [MATS (251221)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md)'s single-turn RLEF to multi-turn RL, performing composite-reward-based stepwise refinement through repeated interaction with the DB environment.**
The paper argues this gap stems from a **single-pass paradigm** that lacks iterative reasoning, schema exploration, and error correction. **SQL-Trail** is a multi-turn RL agent framework that interacts with the DB environment and iteratively refines its predictions using execution feedback. The core ideas are (i) difficulty-adaptive turn-budget allocation and (ii) a composite reward panel that simultaneously encourages SQL correctness and efficient exploration. With just **1,873 training examples**, it matches or exceeds OmniSQL (2.5M examples), achieving **18× higher data efficiency**. The 7B/14B models outperform large commercial systems by 5% on average.

## Progression
- **prev** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
- **prev** [A Multi-agent Text2SQL Framework using SLMs and Execution Feedback (MATS)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md) · 251221 — SQL-Trail extends MATS single-turn RLEF to multi-turn RL (Abstract mention; linkify already done by concurrent worker)
- **prev** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907 — NL-11: single-turn partial-match -> multi-turn RL with 6 composite rewards
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — sequential scaling isolated vs Agentar internal+sequential+parallel synergy (Agentar differentiation table)
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329 — SQL-Trail differentiates against Reasoning-SQL by name (single-turn SQL-specific partial rewards vs multi-turn interleaved feedback)
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224
- **next** [Track-SQL: Enhancing Generative Language Models with Dual-Extractive Modules for Schema and Context Tracking in Multi-turn Text-to-SQL](260306_Track_SQL_Multi_Turn_Context_Tracking.md) · 260306
- **next** [ReViSQL: Achieving Human-Level Text-to-SQL](260320_ReViSQL_Achieving_Human_Level_Text_to_SQL.md) · 260320
- **next** [TRUST-SQL: Tool-Integrated Multi-Turn Reinforcement Learning for Text-to-SQL over Unknown Schemas](260317_TRUST_SQL_Tool_Integrated_Multi_Turn_RL_Text_to_SQL.md) · 260317
- **next** [SERL-SQL: Selective Hindsight Distillation for Text-to-SQL Reinforcement Agentic Learning](260801_Paper_SERL_SQL_Selective_Hindsight_Distillation_For_Text_To_SQL_Reinforcement_Agentic_Learning.md) · 260801 — same interleaved execution-feedback loop, credited unit moved to token spans
- **peer** [Progress-SQL: Improving Reinforcement Learning for Text-to-SQL via Progressive Rewards](260605_Progress_SQL_Improving_RL_For_Text_To_SQL_Via_Progressive_Rewards.md) · 260605
