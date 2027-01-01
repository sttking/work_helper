# Data-aware candidate selection in NL2SQL translation via small separating instances

**Source** arXiv preprint · 2026-05-12 · [original](https://arxiv.org/abs/2605.12319) · Stanislav Kikot, Alexander Shulgin, Yanwei Xu
**Difficulty** L2 · **Verdict** CORE

## Abstract

In NL2SQL translation, in the multi-candidate setting where an LLM produces several candidate SQL queries for the same natural-language question, the selection step that decides which candidate is correct becomes the accuracy bottleneck. Existing selection relies on execution consistency (choosing the majority that produces the same result among candidates) or LLM critique, but it does not work when there are only 2–3 candidates or when they all produce different results. This paper draws on the database-theory concepts of **separating instances** and **provenance**, proposing a data-aware selection method that constructs small synthetic database instances which actively expose the differences among candidates, executes the candidates on them, and compares. On a BIRD-DEV subset it showed significantly superior performance over three baselines under conditions where the number of candidates is small and a consistency score cannot be used.

## Progression
- **prev** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513 — names the 'CSC-SQL family' as the trained-selector camp it displaces with a database-theory separating instance
- **prev** [MSc-SQL: Multi-Sample Critiquing Small Language Models For Text-To-SQL Translation](241016_MSc_SQL_Multi_Sample_Critiquing_Small_Language_Models_Text_to_SQL.md) · 241016
- **prev** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
- **next** [Residual Skill Optimization for Text-to-SQL Ensembles](260522_Residual_Skill_Optimization_Text_to_SQL_Ensembles.md) · 260522
- **see also** [CAPER: Clause-Aligned Process Supervision for Text-to-SQL](260602_CAPER_Clause_Aligned_Process_Supervision_Text_to_SQL.md) · 260602
