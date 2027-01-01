# CAPER: Clause-Aligned Process Supervision for Text-to-SQL

**Source** arXiv preprint · 2026-06-02 · [original](https://arxiv.org/abs/2606.03327) · Lujie Ban, Jiasheng Shi, Jinyang Li, Xiaolin Han, Tsz Nam Chan, Chenhao Ma (affiliations not listed)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Text-to-SQL systems are usually evaluated by query-level execution correctness, but this terminal signal gives almost no information about *which intermediate SQL decision caused the success or failure*.
**Where [PaVeRL-SQL(250907)](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) used partial-match rewards to evaluate the execution result fractionally, CAPER automatically generates clause-level labels via an AST counterfactual between goldSql and the generated SQL, refining the query-level reward to the clause granularity and achieving up to a 15.3% relative EX improvement over GPT-5.4.**
CAPER automatically derives clause-level supervision through counterfactual intervention on the SQL abstract syntax tree (AST), enabling root-cause error localization for reward modeling. With the data so generated, it trains CAPER-9B, a lightweight Clause-PRM that provides clause-boundary feedback for policy optimization and candidate verification. In experiments on BIRD and Spider, clause-aligned supervision improved execution accuracy, achieving up to a 15.3% relative EX improvement over GPT-5.4, and on failure-localization it reached 84.53% accuracy and 90.60% MRR on held-out failures.

## Progression
- **prev** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907 — PaVeRL partial-match reward → CAPER clause-level process reward
- **next** [Progress-SQL: Improving Reinforcement Learning for Text-to-SQL via Progressive Rewards](260605_Progress_SQL_Improving_RL_For_Text_To_SQL_Via_Progressive_Rewards.md) · 260605 — CAPER clause-level process reward → Progress-SQL turn-level progressive reward
- **rival** [ACE-SQL: Adaptive Co-Optimization via Empirical Credit Assignment for Text-to-SQL](260604_Paper_ACE_SQL_Adaptive_Co_Optimization_Empirical_Credit_Assignment_Text_To_SQL.md) · 260604 — process supervision vs execution co-opt
- **peer** [SPOC-SQL: Stage-wise Preference Optimization for Controllable Text-to-SQL](260824_Paper_SPOC_SQL_Stage_Wise_Preference_Optimization_For_Controllable_Text_To_SQL.md) · 260824
- **see also** [DPC: Training-Free Text-to-SQL Candidate Selection via Dual-Paradigm Consistency](260416_DPC_Training_Free_Text_to_SQL_Candidate_Selection.md) · 260416 · [Data-aware candidate selection in NL2SQL translation via small separating instances](260512_Paper_Data_Aware_Candidate_Selection_NL2SQL_Small_Separating_Instances.md) · 260512
