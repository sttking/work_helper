# Progress-SQL: Improving Reinforcement Learning for Text-to-SQL via Progressive Rewards

**Source** arXiv preprint · 2026-06-05 · [original](https://arxiv.org/abs/2606.06825) · Shihao Zhang, Xiaoman Wang, Yuan Liu, Yunshi Lan (corresponding), Weining Qian — **East China Normal University** (all authors)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/YooYoo67/ProgressSQL

## Abstract

Existing approaches to text-to-SQL RL typically optimize a **one-shot reward defined on a single SQL state**. Such a reward, however, provides a thin supervisory signal for *iterative SQL correction* and fails to capture the *degree of improvement* in multi-turn refinement.
**Where [Reward-SQL (250504)](250504_Reward_SQL_Process_Supervised_Rewards_For_Text_to_SQL.md) and [CAPER (260602)](260602_CAPER_Clause_Aligned_Process_Supervision_Text_to_SQL.md) scored steps/clauses within a single SQL, Progress-SQL introduces a multi-turn progressive reward that takes the improvement amount itself between one turn and the next — "initial SQL → final SQL" — as the reward.**
The core is the **Oracle-guided Diagnostic Tree (ODT)** — it abstracts a SQL query into a clause-level structural profile and generates diagnostic feedback for the next turn's refinement. For a dense and robust reward, it combines ODT-based structural alignment and lexical alignment to define a progressive reward that measures the improvement from initial SQL to final SQL. In addition, it adds a **progression latency reward** that prefers reaching the correct answer earlier and an **execution status reward** that encourages recovery from invalid SQL. In experiments on BIRD, Spider, and Spider robustness variants, it showed consistent performance gains on both the primary and robustness evaluations.

## Progression
- **prev** [CAPER: Clause-Aligned Process Supervision for Text-to-SQL](260602_CAPER_Clause_Aligned_Process_Supervision_Text_to_SQL.md) · 260602 — CAPER clause-level process reward → Progress-SQL turn-level progressive reward
- **peer** [Reward-SQL: Boosting Text-to-SQL via Stepwise Reasoning and Process-Supervised Rewards](250504_Reward_SQL_Process_Supervised_Rewards_For_Text_to_SQL.md) · 250504 · [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329 · [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125 · [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506 · [SQLConductor: Search-to-Policy Learning for Step-wise Text-to-SQL Orchestration](260622_Paper_SQLConductor_Search_To_Policy_Learning_For_Step_Wise_Text_To_SQL_Orchestration.md) · 260622
