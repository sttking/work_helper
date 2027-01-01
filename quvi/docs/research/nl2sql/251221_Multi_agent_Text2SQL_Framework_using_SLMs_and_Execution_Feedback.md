# A Multi-agent Text2SQL Framework using Small Language Models and Execution Feedback

**Source** arXiv · 2025-12-21 · [original](https://arxiv.org/abs/2512.18622) · Thanh Dat Hoang, Thanh Trung Huynh, Matthias Weidlich, Thanh Tam Nguyen, Tong Chen, Hongzhi Yin, Quoc Viet Hung Nguyen (Griffith University, Humboldt-Universität zu Berlin)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/thanhdath/mats-sql

## Abstract

LLM-based Text2SQL shows excellent performance, but for privacy and cost reasons enterprises prefer self-hostable SLMs (Small Language Models) over external APIs.
**Overcoming the limitation of [SQL-of-Thought(250830)](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md)'s 6-agent pipeline that relies on a large LLM, a 9B-SLM-based 5-agent structure achieves Spider EX 87.1% while greatly reducing cost.**
However, SLMs lack generalization ability on complex tasks. To solve this, the paper proposes **MATS** (Multi-Agent Text2SQL). By giving SLMs specialized roles via a multi-agent mechanism and aligning the agents with execution-feedback-based reinforcement learning (**RLEF**), it achieves accuracy comparable to large-scale LLMs on a single-GPU server.

## Progression
- **prev** [Dr.Spider: A Diagnostic Evaluation Benchmark towards Text-to-SQL Robustness](230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md) · 230121
- **prev** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
- **prev** [AGENTIQL: An Agent-Inspired Multi-Expert Framework for Text-to-SQL Generation](251012_AGENTIQL_Agent_Inspired_Multi_Expert_Framework.md) · 251012
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224
- **next** [Track-SQL: Enhancing Generative Language Models with Dual-Extractive Modules for Schema and Context Tracking in Multi-turn Text-to-SQL](260306_Track_SQL_Multi_Turn_Context_Tracking.md) · 260306
- **next** [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125 — SQL-Trail extends MATS single-turn RLEF to multi-turn RL (Abstract mention; linkify already done by concurrent worker)
- **rival** [AGRO-SQL: Agentic GRPO with High-Fidelity Data Synthesis](251229_AGRO_SQL_Agentic_GRPO_With_Data_Synthesis.md) · 251229
- **see also** [SIRIUS-SQL: Anchoring Multi-Candidate Text-to-SQL in Execution Feedback](260531_SIRIUS_SQL_Anchoring_Multi_Candidate_Text_To_SQL_In_Execution_Feedback.md) · 260531
