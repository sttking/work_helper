# SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction

**Source** arXiv · 2025-08-30 · [original](https://arxiv.org/abs/2509.00581) · Saumya Chaturvedi (MPI-SWS), Aman Chadha (AWS GenAI), Laurent Bindschaedler (MPI-SWS)
**Difficulty** L2 · **Verdict** CORE

## Abstract

For the Text-to-SQL problem of converting natural language queries into SQL, it proposes **SQL-of-Thought**, a multi-agent framework leveraging in-context learning and chain-of-thought.
**Going beyond the 4-agent + Unit Tester execution-based correction of [CHESS(240527)](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md), it overcomes the limitations of static correction with a 6-agent structure and error-taxonomy-based guided correction.**
It decomposes the task into the stages of schema linking, subproblem identification, query plan generation, SQL generation, and a guided correction loop, and introduces **taxonomy-guided dynamic error modification** instead of conventional execution-based static correction. Achieves SOTA on the Spider dataset and its variants.

## Progression
- **prev** [NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md) · 250315
- **prev** [CHESS: Contextual Harnessing for Efficient SQL Synthesis](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) · 240527
- **prev** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825 — NL-1 Order3->4 (5 days apart, opposite levers): persistent KB vs pipeline depth + error taxonomy
- **prev** [MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) · 231218
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **prev** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
- **prev** [RetrySQL: text-to-SQL training with retry data for self-correcting query generation](250703_RetrySQL_Text_to_SQL_Training_With_Retry_Data.md) · 250703 — 6-agent error-taxonomy correction vs single self-correcting model
- **prev** [XiYan-SQL: A Novel Multi-Generator Framework for Text-to-SQL](250707_XiYan_SQL_Multi_Generator_Framework.md) · 250707 — parallel multi-generator ensemble vs 6-agent sequential pipeline
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224
- **prev** [ACT-SQL: In-Context Learning for Text-to-SQL with Automatically-Generated Chain-of-Thought](231026_ACT_SQL_Auto_CoT_Text_to_SQL.md) · 231026 — SQL-of-Thought benchmarks against ACT-SQL's Spider figure in its comparison table
- **next** [A Multi-agent Text2SQL Framework using SLMs and Execution Feedback (MATS)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md) · 251221
- **next** [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125
- **next** [ErrorLLM: Modeling SQL Errors for Text-to-SQL Refinement](260304_ErrorLLM_Modeling_SQL_Errors_For_Text_to_SQL_Refinement.md) · 260304
- **next** [LIFT: Last-Mile Fine-Tuning for Table Explicitation](../model_training/260513_Paper_LIFT_Last_Mile_Fine_Tuning_Table_Explicitation.md) · 260513
- **next** [Why, Where, How: Taxonomy-guided Error Grounding for Code Repair in NL2SQL](261004_Paper_Why_Where_How_Taxonomy_Guided_Error_Grounding_For_Code_Repair_In_NL2SQL.md) · 261004 — SQL-of-Thought diagnoses with an error taxonomy and then regenerates the whole query; TEG grounds the diagnosed type into which constructs to mask and which edit to request
- **rival** [SafeQL: Search-based Refinement for Safe and Efficient LLM-based Text-to-SQL](260810_Paper_SafeQL_Search_Based_Refinement_For_Safe_And_Efficient_LLM_Based_Text_To_SQL.md) · 260810 — Correction Plan regeneration vs component-local safe-space repair
- **see also** [Don't Blindly Trust It: How Unreliable Feedback Breaks Tool-Using LLM Agents](../agent_engineering/260619_Paper_Dont_Blindly_Trust_It_How_Unreliable_Feedback_Breaks_Tool_Using_LLM_Agents.md) · 260619
