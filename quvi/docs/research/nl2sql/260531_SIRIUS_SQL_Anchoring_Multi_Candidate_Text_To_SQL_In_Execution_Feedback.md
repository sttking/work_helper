# SIRIUS-SQL: Anchoring Multi-Candidate Text-to-SQL in Execution Feedback

**Source** arXiv preprint · 2026-05-31 · [original](https://arxiv.org/abs/2606.01246) · Leo Luo, Haining Xie, Siqi Shen, Zhipeng Ma, Rui Ling, Hang Xu, Hefeng Jiang, Dingwei Chen, Yang Li, Peng Chen, Jie Jiang — **TEG, Tencent Inc.** and **Peking University**
**Difficulty** L3 · **Verdict** CORE

## Abstract

Points out three weaknesses of multi-candidate Text-to-SQL systems for complex database schemas: (1) **redundant candidates** coming from a single generator, (2) **generic error correction** that does not distinguish error types, and (3) a **single-angle selection** strategy.
**Where [CSC-SQL(250513)](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) combined a self-consistency candidate pool and corrective revision via GRPO, SIRIUS-SQL refines candidate selection with an execution-grounded lifecycle that distinguishes execution results by type and a confidence-gated hybrid selector, achieving 75.88% on BIRD dev.**
To address these, SIRIUS-SQL combines a SIRIUS-32B generator trained with difficulty-smoothing RL, an execution-grounded lifecycle that distinguishes execution results by type, and a confidence-gated hybrid selector. It achieves **75.88%** accuracy on BIRD dev and **91.20%** on SPIDER test.

## Progression
- **prev** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — BIRD-dev benchmark chain: two generalist-pairing configs surpass Agentar-Scale-SQL
- **next** [BASIL-W: Scope-Aware Evidence for Text-to-SQL Selection](261126_Paper_BASIL_W_Scope_Aware_Evidence_For_Text_To_SQL_Selection.md) · 261126 — SIRIUS types execution results for its selector; BASIL-W adds completion status and certified scope to each result, so a truncated preview stops counting as proof of absence
- **peer** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002 · [DPC: Training-Free Text-to-SQL Candidate Selection via Dual-Paradigm Consistency](260416_DPC_Training_Free_Text_to_SQL_Candidate_Selection.md) · 260416
- **see also** [A Multi-agent Text2SQL Framework using SLMs and Execution Feedback (MATS)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md) · 251221 · [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211
