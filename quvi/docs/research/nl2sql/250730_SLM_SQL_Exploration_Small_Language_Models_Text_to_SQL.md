# SLM-SQL: An Exploration of Small Language Models for Text-to-SQL

**Source** arXiv · 2025-07-30 · [original](https://arxiv.org/abs/2507.22478) · Lei Sheng, Shuai-Shuai Xu
**Difficulty** L2 · **Verdict** CORE

## Abstract

A study exploring the feasibility of performing text-to-SQL with ultra-small language models of 0.5B-1.5B parameters.
**Going further down from where [DataGpt-SQL-7B(240924)](240924_DataGpt_SQL_7B_Open_Source_Language_Model_Text_to_SQL.md) achieved Spider 87.2% via 7B SFT + preference optimization, into the even smaller 0.5-1.5B regime, a 1.5B model surpasses 7B/32B models at BIRD dev 67.08% via SFT+GRPO+corrective self-consistency.**
It applies SFT + GRPO RL on two datasets derived from SynSQL-2.5M (SynSQL-Think-916K, SynSQL-Merge-Think-310K) and combines a **corrective self-consistency** inference strategy. The 0.5B model achieves BIRD dev **56.87%** and the 1.5B model **67.08%**, an average improvement of **+31.4pp** across 5 models. The 1.5B surpasses 7B models (Qwen2.5-Coder-7B 66.10%) and 32B models (XiYanSQL-32B 67.01%).

## Progression
- **prev** [Blar-SQL: Faster, Stronger, Smaller NL2SQL](240104_Blar_SQL_Faster_Stronger_Smaller_NL2SQL.md) · 240104
- **prev** [DataGpt-SQL-7B: An Open-Source Language Model for Text-to-SQL](240924_DataGpt_SQL_7B_Open_Source_Language_Model_Text_to_SQL.md) · 240924
- **prev** [DTS-SQL: Decomposed Text-to-SQL with Small Large Language Models](240202_DTS_SQL_Decomposed_Text_to_SQL_With_Small_LLMs.md) · 240202 — NL-10: 7B two-stage decomposition FT -> 0.5-1.5B SFT+GRPO+corrective self-consistency
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — 7B GRPO BIRD 71.83% vs 1.5B 67.08% — 4.7x smaller at a -4.75pp gap
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304 — same SynSQL-2.5M base, re-derived (Think-916K / Merge-Think-310K) for the 0.5-1.5B regime
- **prev** [RetrySQL: text-to-SQL training with retry data for self-correcting query generation](250703_RetrySQL_Text_to_SQL_Training_With_Retry_Data.md) · 250703
- **prev** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513 — SLM-SQL adopts CSC-SQL's corrective self-consistency as its inference stage and lists CSC-SQL-3B as a baseline; ablation puts the technique at -5.91 EX when removed
- **peer** [ReSQL: Self-Improving Framework for Reasoning-Aware Text-to-SQL Dataset Generation](260702_Paper_ReSQL_Self_Improving_Framework_For_Reasoning_Aware_Text_To_SQL_Dataset_Generation.md) · 260702
