# CSC-SQL: Corrective Self-Consistency in Text-to-SQL via Reinforcement Learning

**Source** arXiv · 2025-05-13 · [original](https://arxiv.org/abs/2505.13271) · Lei Sheng (Wuhan University of Technology, corresponding), Shuai-Shuai Xu (University of Science and Technology of China)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/CycloneBoy/csc_sql (open sourced)

## Abstract

Self-Consistency (majority voting) and Self-Correction are each representative test-time scaling techniques, but on their own they have limits. **On the foundation laid by [CHASE-SQL(241002)](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md), which established the NL-8 candidate-selection progression with 3 generators + DPO pairwise selection, and [ReEx-SQL(250512)](250512_ReEx_SQL_Execution_Aware_RL_For_Text_to_SQL.md), which introduced an execution-aware reward as the starting point of NL-11 multi-turn RL, CSC-SQL jointly trains the self-consistency candidate pool and corrective revision with GRPO, pushing BIRD test to 73.67%.** CSC-SQL proposes a Corrective Self-Consistency framework that **combines the two techniques**: it extracts the SQL of the top-2 majority-vote groups from parallel sampling and then **corrects them with a merge-revision model**. Reinforcement-learning both the generation model and the revision model with GRPO, it achieves **BIRD test 71.72% with a 7B model** and **73.67% with a 32B model**. The added cost is only 3–58%.

## Progression
- **prev** [Teaching Large Language Models to Self-Debug](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) · 230411
- **prev** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
- **prev** [ReEx-SQL: Reasoning with Execution-Aware RL for Text-to-SQL](250512_ReEx_SQL_Execution_Aware_RL_For_Text_to_SQL.md) · 250512
- **prev** [Robust Text-to-SQL Generation with Execution-Guided Decoding](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) · 180709 — EGD's abstract names CSC-SQL's corrective self-consistency as a modern descendant of decode-time execution
- **next** [Knowing When to Stop: Predicting Execution-Consistency Convergence in Text-to-SQL](260704_Paper_Knowing_When_To_Stop_Predicting_Execution_Consistency_Convergence_Text_To_SQL.md) · 260704 — NL-8: adaptive per-question sampling budget extends CSC-SQL fixed-budget self-consistency (Abstract lineage)
- **next** [DPC: Training-Free Text-to-SQL Candidate Selection via Dual-Paradigm Consistency](260416_DPC_Training_Free_Text_to_SQL_Candidate_Selection.md) · 260416
- **next** [Residual Skill Optimization for Text-to-SQL Ensembles](260522_Residual_Skill_Optimization_Text_to_SQL_Ensembles.md) · 260522
- **next** [SIRIUS-SQL: Anchoring Multi-Candidate Text-to-SQL in Execution Feedback](260531_SIRIUS_SQL_Anchoring_Multi_Candidate_Text_To_SQL_In_Execution_Feedback.md) · 260531
- **next** [GradeSQL: Test-Time Inference with Outcome Reward Models for Text-to-SQL Generation](250901_GradeSQL_Test_Time_Inference_Outcome_Reward_Models.md) · 250901 — NL-8: execution-based corrective self-consistency -> execution-free ORM selection
- **next** [RetrySQL: text-to-SQL training with retry data for self-correcting query generation](250703_RetrySQL_Text_to_SQL_Training_With_Retry_Data.md) · 250703 — RetrySQL differentiation table: inference-time corrective self-consistency vs training-time internalization
- **next** [SLM-SQL: An Exploration of Small Language Models for Text-to-SQL](250730_SLM_SQL_Exploration_Small_Language_Models_Text_to_SQL.md) · 250730 — SLM-SQL adopts CSC-SQL's corrective self-consistency as its inference stage and lists CSC-SQL-3B as a baseline; ablation puts the technique at -5.91 EX when removed
- **next** [ErrorLLM: Modeling SQL Errors for Text-to-SQL Refinement](260304_ErrorLLM_Modeling_SQL_Errors_For_Text_to_SQL_Refinement.md) · 260304 — ErrorLLM's differentiation table positions explicit error-detection modeling against CSC-SQL's candidate-selection-based correction
- **next** [Data-aware candidate selection in NL2SQL translation via small separating instances](260512_Paper_Data_Aware_Candidate_Selection_NL2SQL_Small_Separating_Instances.md) · 260512 — names the 'CSC-SQL family' as the trained-selector camp it displaces with a database-theory separating instance
- **rival** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — same simple reward (execution + format), opposite budget allocation: sampling + trained merge-revision at inference vs a single better-trained pass
- **see also** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825
