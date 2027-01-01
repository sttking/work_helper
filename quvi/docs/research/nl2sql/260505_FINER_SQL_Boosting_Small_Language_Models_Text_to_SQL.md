# FINER-SQL: Boosting Small Language Models for Text-to-SQL

**Source** arXiv preprint · 2026-05-05 · [original](https://arxiv.org/abs/2605.03465) · Thanh Dat Hoang, Thanh Trung Huynh, Matthias Weidlich, Thanh Tam Nguyen, Tong Chen, Hongzhi Yin, Quoc Viet Hung Nguyen
**Difficulty** L3 · **Verdict** CORE

## Abstract

Large-LLM-based text-to-SQL is hard to deploy in enterprises due to cost, latency, and privacy constraints, while small models achieve low accuracy with simple fine-tuning alone. This paper proposes the reinforcement-learning-based FINER-SQL, introducing a **dense, interpretable reward** in place of the conventional binary correctness reward. Two rewards are central — (1) the **memory reward** aligns the reasoning path with verified execution traces, and (2) the **atomic reward** evaluates operation-level accuracy, granting partial credit to queries that are structurally valid but partially incomplete. On standard benchmarks a 3B model achieves performance rivaling much larger models while cutting inference time to about 5.57 seconds per sample, making it suitable for privacy-conscious deployment.

## Progression
- **prev** [R$^3$-SQL: Ranking Reward and Resampling for Text-to-SQL](260428_R3_SQL_Ranking_Reward_Resampling_Text_To_SQL.md) · 260428
- **next** [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506
- **see also** [BAP-SQL: Budget-Aware Observation Planning for Agentic Text-to-SQL](260803_Paper_BAP_SQL_Budget_Aware_Observation_Planning_For_Agentic_Text_To_SQL.md) · 260803
