# MTSQL-R1: Towards Long-Horizon Multi-Turn Text-to-SQL via Agentic Training

**Source** arXiv preprint · 2025-10-12 · [original](https://arxiv.org/abs/2510.12831) · Taicheng Guo¹·², Hai Wang², ChaoChun Liu², Mohsen Golalikhani², Xin Chen³, Xiangliang Zhang¹, Chandan K. Reddy² — ¹University of Notre Dame · ²**Amazon** · ³Salesforce. First author's work done during an **Amazon internship**; corresponding authors span Notre Dame and Amazon.
**Difficulty** L3 · **Verdict** CORE

## Abstract

**[MTIR-SQL(251025)](251025_MTIR_SQL_Multi_Turn_Tool_Integrated_Reasoning_RL.md) showed iterative refinement of a single model via multi-turn tool-integrated RL, but did not formalize long-horizon dialogue consistency and environment-feedback integration as an MDP framework.** This paper formalizes multi-turn text-to-SQL as a **Markov Decision Process (MDP)** and proposes **MTSQL-R1, an agentic training framework for long-horizon multi-turn Text-to-SQL**, in which an agent interacts with (i) **a database for execution feedback** and (ii) **a persistent dialogue memory for coherence verification**, performing an iterative **propose → execute → verify → refine** cycle until all checks pass. Unlike prior "short-horizon" systems that emit one query per turn without execution, explicit verification or refinement — which yields non-executable or incoherent outputs — it generates accurate SQL while maintaining dialogue coherence through environment-driven verification and memory-guided refinement. Experiments on **CoSQL and SParC** show MTSQL-R1 consistently outperforms strong baselines at matched model size, with **1.7B/4B Qwen-3 models beating far larger frontier LLMs** on this task.

## Progression
- **prev** [IGSQL: Database Schema Interaction Graph Based Neural Model for Context-Dependent Text-to-SQL Generation](201105_IGSQL_Database_Schema_Interaction_Graph_Context_Dependent.md) · 201105
- **prev** [Editing-Based SQL Query Generation for Cross-Domain Context-Dependent Questions (EditSQL)](190900_EditSQL_Editing_Based_SQL_Generation_Cross_Domain.md) · 190902
- **next** [MTIR-SQL: Multi-Turn Tool-Integrated Reasoning RL for Text-to-SQL](251025_MTIR_SQL_Multi_Turn_Tool_Integrated_Reasoning_RL.md) · 251025
- **next** [TRUST-SQL: Tool-Integrated Multi-Turn Reinforcement Learning for Text-to-SQL over Unknown Schemas](260317_TRUST_SQL_Tool_Integrated_Multi_Turn_RL_Text_to_SQL.md) · 260317
