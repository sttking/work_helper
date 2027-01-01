# CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL

**Source** ICLR 2025 · 2024-10-02 · [original](https://arxiv.org/abs/2410.01943) · Mohammadreza Pourreza, Hailong Li, Ruoxi Sun, Yeounoh Chung, Gaurav Tarlok Kakkar, Yu Gan, Fatma Ozcan, Sercan O. Arik (Google Cloud AI Research), Shayan Talaei, Amin Saberi (Stanford University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**Continuing the line from [SQL-PaLM(230526)](230526_SQL_PaLM_Improved_LLM_Adaptation_Text_to_SQL.md)'s execution consistency and [MCS-SQL(240513)](240513_MCS_SQL_Multiple_Prompts_Multiple_Choice_Selection.md)'s multi-prompt selection,** a framework that generates diverse candidates with three complementary SQL generators (Divide-and-Conquer CoT, Query Plan CoT, Online Synthetic Example Generation), and a **fine-tuned pairwise selection agent** picks the best candidate. Achieves BIRD **73.01% dev / 73.0% test** and Spider test **87.6%** with Gemini 1.5 Pro.

> 🔴 **Sourcing correction (2026-07-30).** Three claims previously here are **absent from the paper**: (a) the selector is trained with **DPO** — neither "DPO" nor "Direct Preference Optimization" appears anywhere; the paper trains *"a model with a classification objective to compare only two candidates at a time"*; (b) an **open-source configuration using Mistral Large + Qwen-2.5-coder**; (c) the figure **70.33%**. The paper evaluates only proprietary models. "Preference optimized" in the title refers to learning pairwise preferences via that classifier, not to a preference-optimization algorithm.

## Progression
- **prev** [LEVER: Learning to Verify Language-to-Code Generation with Execution](230214_LEVER_Learning_To_Verify_Language_to_Code_Generation.md) · 230216
- **prev** [SQL-PaLM: Improved Large Language Model Adaptation for Text-to-SQL](230526_SQL_PaLM_Improved_LLM_Adaptation_Text_to_SQL.md) · 230526
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **prev** [MCS-SQL: Leveraging Multiple Prompts and Multiple-Choice Selection For Text-to-SQL](240513_MCS_SQL_Multiple_Prompts_Multiple_Choice_Selection.md) · 240513
- **next** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929
- **next** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513
- **next** [Residual Skill Optimization for Text-to-SQL Ensembles](260522_Residual_Skill_Optimization_Text_to_SQL_Ensembles.md) · 260522
- **next** [GradeSQL: Test-Time Inference with Outcome Reward Models for Text-to-SQL Generation](250901_GradeSQL_Test_Time_Inference_Outcome_Reward_Models.md) · 250901 — NL-8: DPO preference internalized at training -> separate ORM at test time (generation/eval decoupled)
- **next** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
- **next** [XiYan-SQL: A Novel Multi-Generator Framework for Text-to-SQL](250707_XiYan_SQL_Multi_Generator_Framework.md) · 250707 — NL-8: 3 prompting strategies + DPO pairwise selection -> 5 specialized generators x 2 schemas + fine-tuned selector, BIRD 74.79 -> 75.63
- **next** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329
- **next** [Data-aware candidate selection in NL2SQL translation via small separating instances](260512_Paper_Data_Aware_Candidate_Selection_NL2SQL_Small_Separating_Instances.md) · 260512
- **next** [Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL](250121_Is_Long_Context_All_You_Need_NL2SQL.md) · 250121 — differentiation-table comparison: CHASE-SQL uses fine-tuning + self-consistency, this paper matches fine-tuned-class accuracy with neither
- **next** [KwaiSQL: Preference-Optimized Selection for Enhanced Text-to-SQL Generation](261127_Paper_KwaiSQL_Preference_Optimized_Selection_For_Enhanced_Text_To_SQL_Generation.md) · 261127 — CHASE-SQL trains a separate pairwise selector; KwaiSQL applies pairwise selection DPO to the generator itself and shows it lifts generation pass@16 by 1.04pp
- **peer** [SIRIUS-SQL: Anchoring Multi-Candidate Text-to-SQL in Execution Feedback](260531_SIRIUS_SQL_Anchoring_Multi_Candidate_Text_To_SQL_In_Execution_Feedback.md) · 260531
- **see also** [Benchmarking Text-to-Python against Text-to-SQL: The Impact of Explicit Logic and Ambiguity](260122_Benchmarking_Text_to_Python_Against_Text_to_SQL.md) · 260122
