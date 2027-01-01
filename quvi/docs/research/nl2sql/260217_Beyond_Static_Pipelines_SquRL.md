# Beyond Static Pipelines: Learning Dynamic Workflows for Text-to-SQL

**Source** arXiv · 2026-02-17 · [original](https://arxiv.org/abs/2602.15564) · Yihan Wang, Peiyu Liu, Runyu Chen, Wei Xu
**Difficulty** L3 · **Verdict** CORE

## Abstract

Existing Text-to-SQL systems rely on a **fixed workflow (static pipeline)**, applying the same processing steps to every query.
**Where [AGRO-SQL (251229)](251229_AGRO_SQL_Agentic_GRPO_With_Data_Synthesis.md) strengthened fixed-agent reasoning with Agentic GRPO, SquRL uses RL to learn to dynamically compose the pipeline structure itself per query, achieving consistent improvement over the best static workflow and 86.58% on Spider-Test with a 7B model.**
This paper theoretically proves that this fixed-workflow assumption is a **core bottleneck** rather than model capacity, and proposes the SquRL framework, which **dynamically composes the workflow** at inference time. SquRL composes the optimal per-query workflow by combining modular actors, and learns this dynamic policy via GRPO-based reinforcement learning. With a **7B model** it achieves **86.58%** on Spider-Test and **67.60%** on BIRD-Dev — a consistent improvement over the best static workflow, with the gap maximized especially on complex queries.

## Progression
- **prev** [SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation](250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md) · 250923
- **prev** [AGRO-SQL: Agentic GRPO with High-Fidelity Data Synthesis](251229_AGRO_SQL_Agentic_GRPO_With_Data_Synthesis.md) · 251229
- **prev** [MARS-SQL: Multi-Agent RL Framework for Text-to-SQL](251102_MARS_SQL_Multi_Agent_RL_Framework.md) · 251102 — SquRL diff-table names MARS-SQL (2511 review)
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — fixed agent structure -> actor masking for robustness under partial actor sets
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — SquRL's differentiation table treats Arctic-Text2SQL-R1's simple-reward single fixed pipeline as the thing its RL-learned dynamic actor combination replaces
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224 — SquRL differentiation row: Alpha-SQL strengthens search within a fixed pipeline vs dynamically composing the pipeline itself (workflow-level optimization)
- **next** [ReViSQL: Achieving Human-Level Text-to-SQL](260320_ReViSQL_Achieving_Human_Level_Text_to_SQL.md) · 260320
- **next** [Parser-Free Querying of Security Logs](260521_Parser_Free_Querying_Security_Logs_Sieve.md) · 260521
- **next** [100x Cost & Latency Reduction: Performance Analysis of AI Query Approximation using Lightweight Proxy Models](260316_AI_Query_Approximation_Proxy_Models.md) · 260316
- **next** [TRUST-SQL: Tool-Integrated Multi-Turn Reinforcement Learning for Text-to-SQL over Unknown Schemas](260317_TRUST_SQL_Tool_Integrated_Multi_Turn_RL_Text_to_SQL.md) · 260317
