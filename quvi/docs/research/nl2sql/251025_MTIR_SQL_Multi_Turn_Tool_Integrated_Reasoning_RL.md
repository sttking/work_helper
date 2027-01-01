# MTIR-SQL: Multi-turn Tool-Integrated Reasoning Reinforcement Learning for Text-to-SQL

**Source** arXiv · 2025-10-25 · [original](https://arxiv.org/abs/2510.25510) · Zekun Xu, Siyu Xia, Chuhuai Yue, Jiajun Chai, Mingxue Tian, Xiaohan Wang, Wei Lin, Haoxuan Li, Guojun Yin
**Difficulty** L3 · **Verdict** CORE

## Abstract

For Text-to-SQL, this paper proposes a **multi-turn tool-integrated RL framework that integrates execution feedback at every reasoning step**.
**Where [MTSQL-R1 (251012)](251012_MTSQL_R1_Multi_Turn_Text_to_SQL_Via_Agentic_Training.md) formalized multi-turn as an MDP and introduced persistent dialogue memory, MTIR-SQL stabilizes tool-integrated training with GRPO-Filter (trajectory filtering + KL loss removal), achieving 64.4% on BIRD dev with a single Qwen3-4B model.**
Unlike conventional single-pass approaches, it constructs a **tool-integrated reasoning** loop in which the model generates SQL, executes it against the DB, observes the results, and iteratively refines. By introducing **GRPO-Filter** — standard GRPO adapted to the multi-turn setting — it secures training stability through trajectory filtering and KL loss removal. A **single Qwen3-4B model** achieves BIRD dev **64.4%** and Spider dev **82.4%** — competitive with 10B–30B parameter models and on par with ChatGPT+CoT.

## Progression
- **prev** [MTSQL-R1: Towards Long-Horizon Multi-Turn Text-to-SQL via Agentic Training](251012_MTSQL_R1_Multi_Turn_Text_to_SQL_Via_Agentic_Training.md) · 251012
- **prev** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907
- **next** [MARS-SQL: Multi-Agent RL Framework for Text-to-SQL](251102_MARS_SQL_Multi_Agent_RL_Framework.md) · 251102
- **next** [JT-DA: Enhancing Data Analysis with Tool-Integrated Table Reasoning Large Language Models](251207_Paper_JT_DA_Enhancing_Data_Analysis_With_Tool_Integrated_Table_Reasoning_Large_Language_Models.md) · 251207
- **next** [TRUST-SQL: Tool-Integrated Multi-Turn Reinforcement Learning for Text-to-SQL over Unknown Schemas](260317_TRUST_SQL_Tool_Integrated_Multi_Turn_RL_Text_to_SQL.md) · 260317
