# MARS-SQL: A Multi-Agent Reinforcement Learning Framework for Text-to-SQL

**Source** arXiv · 2025-11-02 · [original](https://arxiv.org/abs/2511.01008) · Haolin Yang*, Jipeng Zhang* (equal contribution), Zhitao He, Yi R. Fung (Hong Kong University of Science and Technology)
**Difficulty** L3 · **Verdict** CORE
- **Base model**: Qwen2.5-Coder-7B-Instruct — **all three agents are 7B**, which is what makes the headline competitive against 14B/32B/proprietary systems

## Abstract

Complex Text-to-SQL requires interaction with the environment and self-correction, but existing approaches rely on single-pass generation by a single model.
**Building on [MTIR-SQL (251025)](251025_MTIR_SQL_Multi_Turn_Tool_Integrated_Reasoning_RL.md), which established single-model tool-integrated multi-turn RL, MARS-SQL combines RL with a Grounding · Generation · Validation 3-agent division of labor to achieve 77.84% SOTA on BIRD dev.**
**MARS-SQL** is a multi-agent RL framework composed of three specialized agents — **Grounding** (schema linking), **Generation** (multi-turn SQL generation), **Validation** (verification/selection). The Generation Agent interacts with a real DB through a **ReAct-style Think-Act-Observe** loop, iteratively refining the SQL, and the Validation Agent selects the optimal trajectory via generative probability modeling. Achieves SOTA on BIRD dev **77.84%** and Spider test **89.75%**.

## Progression
- **prev** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907
- **prev** [AGENTIQL: An Agent-Inspired Multi-Expert Framework for Text-to-SQL Generation](251012_AGENTIQL_Agent_Inspired_Multi_Expert_Framework.md) · 251012
- **prev** [MTIR-SQL: Multi-Turn Tool-Integrated Reasoning RL for Text-to-SQL](251025_MTIR_SQL_Multi_Turn_Tool_Integrated_Reasoning_RL.md) · 251025
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — rival remedy: agent specialization vs scaling orchestration, BIRD 77.84 vs 81.67 (MARS differentiation table)
- **prev** [XiYan-SQL: A Novel Multi-Generator Framework for Text-to-SQL](250707_XiYan_SQL_Multi_Generator_Framework.md) · 250707 — MARS-SQL differentiation table: ensemble diversity vs 3-agent role division, on par on Spider-test
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329 — MARS-SQL benchmarks against Reasoning-SQL 14B by name (72.29 -> 77.84, multi-agent RL over single-model partial reward)
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — MARS-SQL's main results table carries Arctic-Text2SQL-R1 as its single-model RL baseline
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224 — MARS-SQL differentiation row: Alpha-SQL MCTS over static DB lookup vs real-time DB interaction (executes queries for feedback in the Act step)
- **next** [AGRO-SQL: Agentic GRPO with High-Fidelity Data Synthesis](251229_AGRO_SQL_Agentic_GRPO_With_Data_Synthesis.md) · 251229
- **next** [TRUST-SQL: Tool-Integrated Multi-Turn Reinforcement Learning for Text-to-SQL over Unknown Schemas](260317_TRUST_SQL_Tool_Integrated_Multi_Turn_RL_Text_to_SQL.md) · 260317
- **next** [Beyond Static Pipelines: Learning Dynamic Workflows for Text-to-SQL (SquRL)](260217_Beyond_Static_Pipelines_SquRL.md) · 260217 — SquRL diff-table names MARS-SQL (2511 review)
