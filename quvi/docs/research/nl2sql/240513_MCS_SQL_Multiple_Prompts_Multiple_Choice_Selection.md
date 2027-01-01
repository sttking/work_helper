# MCS-SQL: Leveraging Multiple Prompts and Multiple-Choice Selection For Text-to-SQL Generation

**Source** COLING 2025 · 2024-05-13 · [original](https://arxiv.org/abs/2405.07467) · Dongjun Lee, Choongwon Park, Jaehyuk Kim, Heesoo Park — **Dunamu** (`@dunamu.com`), i.e. an industry paper from a Korean fintech
**Difficulty** L2 · **Verdict** CORE

## Abstract

**In the line where [SQL-PaLM(230526)](230526_SQL_PaLM_Improved_LLM_Adaptation_Text_to_SQL.md) systematized execution-based consistency,** this is a 3-stage approach that addresses the LLM's prompt-sensitivity problem by generating diverse SQL candidates with multiple prompts and selecting the optimal candidate via **LLM-based multiple-choice selection**. From 5 prompts × 20 responses = 100 candidates, with confidence filtering + MCS, it achieves BIRD test **65.5%** and Spider test **89.6%** (SOTA among ICL methods).

## Progression
- **prev** [SQL-PaLM: Improved Large Language Model Adaptation for Text-to-SQL](230526_SQL_PaLM_Improved_LLM_Adaptation_Text_to_SQL.md) · 230526
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **prev** [MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) · 231218 — MCS-SQL differentiation: +5.9pp over MAC-SQL on BIRD test without agents, via multi-prompt + LLM MCS
- **next** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606 — EGES's dynamic early stopping vs fixed-N sampling (100 candidates), compared at Spider 89.5/89.6
- **next** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
- **next** [MSc-SQL: Multi-Sample Critiquing Small Language Models For Text-To-SQL Translation](241016_MSc_SQL_Multi_Sample_Critiquing_Small_Language_Models_Text_to_SQL.md) · 241016
- **next** [GradeSQL: Test-Time Inference with Outcome Reward Models for Text-to-SQL Generation](250901_GradeSQL_Test_Time_Inference_Outcome_Reward_Models.md) · 250901 — NL-8 candidate selection: LLM-as-selector over 100 candidates -> dedicated ORM scorer (GradeSQL differentiation table)
- **next** [BASIL-W: Scope-Aware Evidence for Text-to-SQL Selection](261126_Paper_BASIL_W_Scope_Aware_Evidence_For_Text_To_SQL_Selection.md) · 261126 — the multiple-choice pick over execution results is BASIL-W's strongest matched baseline; scoping the same evidence beats it by 1.58 (Spider) and 1.76 (BIRD dev) on one candidate pool
- **next** [KwaiSQL: Preference-Optimized Selection for Enhanced Text-to-SQL Generation](261127_Paper_KwaiSQL_Preference_Optimized_Selection_For_Enhanced_Text_To_SQL_Generation.md) · 261127 — MCS-SQL shares one GPT-4 between generation and selection by switching the prompt; KwaiSQL shares one checkpoint and trains the selection role, then measures what that training does to generation
