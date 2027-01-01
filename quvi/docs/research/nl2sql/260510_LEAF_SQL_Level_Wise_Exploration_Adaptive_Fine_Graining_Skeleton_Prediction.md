# LEAF-SQL: Level-wise Exploration with Adaptive Fine-graining for Text-to-SQL Skeleton Prediction

**Source** arXiv preprint · 2026-05-10 · [original](https://arxiv.org/abs/2605.09295) · Zhao Tan, Xiping Liu, Qing Shu, Qizhi Wan, Dexi Liu, Changxuan Wan
**Difficulty** L3 · **Verdict** CORE

## Abstract

In text-to-SQL, LLMs handle simple queries well but still fail frequently on complex queries that are deeply nested or contain multiple clauses. LEAF-SQL reformulates SQL skeleton prediction as a **tree search procedure**, defining a hierarchical skeleton structure and combining two auxiliary agents — a Skeleton Formulation Agent and a Skeleton Evaluation Agent. The formulation agent generates diverse candidates at each level, and the evaluation agent prunes efficiently to keep the cost of deep exploration in check. On the BIRD hidden test set it achieves **71.6%** execution accuracy, surpassing existing skeleton-based approaches that use the same backbone.

## Progression
- **prev** [RESDSQL: Decoupling Schema Linking and Skeleton Parsing for Text-to-SQL](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) · 230212
- **prev** [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211
- **prev** [PExA: Parallel Exploration Agent for Complex Text-to-SQL](260424_PExA_Parallel_Exploration_Agent_Complex_Text_to_SQL.md) · 260424
- **prev** [FlexSQL: Flexible Exploration and Execution Make Better Text-to-SQL Agents](260504_FlexSQL_Flexible_Exploration_Execution_Better_Text_to_SQL_Agents.md) · 260504
