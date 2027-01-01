# DPC: Training-Free Text-to-SQL Candidate Selection via Dual-Paradigm Consistency

**Source** ACL 2026 · 2026-04-16 · [original](https://arxiv.org/abs/2604.15163) · Boyan Li, Ou Ocean Kun Hei, Yue Yu, Yuyu Luo† (†corresponding) — **The Hong Kong University of Science and Technology (Guangzhou)**. Code: `github.com/HKUSTDial/DPC`
**Difficulty** L2 · **Verdict** CORE

## Abstract

**Where "CHASE-SQL" (241002) and [CSC-SQL (250513)](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) addressed applying RL to candidate selection, this work extends the candidate-selection line with dual-pass selection.**

It addresses the "Generation-Selection Gap" problem, where LLMs generate SQL effectively but cannot independently verify its correctness without an execution oracle. **DPC (Dual-Paradigm Consistency)** proposes a training-free framework that redefines SQL selection from a probabilistic guess over hidden data into **deterministic verification over visible data**. A multi-agent system composed of three agents (SLICER, TESTER, SOLVER) constructs a Minimal Distinguishing Database and cross-validates SQL execution results against a Python/Pandas solution. It achieves an improvement of up to **2.2%** over existing methods such as Self-Consistency on the BIRD and Spider benchmarks.

## Progression
- **prev** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513
- **prev** [Benchmarking Text-to-Python against Text-to-SQL: The Impact of Explicit Logic and Ambiguity](260122_Benchmarking_Text_to_Python_Against_Text_to_SQL.md) · 260122
- **next** [SynSQL: Synthesizing Relational Databases for Robust Evaluation of Text-to-SQL Systems](260429_SynSQL_Synthesizing_Relational_Databases_Robust_Evaluation_Text_to_SQL.md) · 260429
- **next** [R$^3$-SQL: Ranking Reward and Resampling for Text-to-SQL](260428_R3_SQL_Ranking_Reward_Resampling_Text_To_SQL.md) · 260428
- **next** [Residual Skill Optimization for Text-to-SQL Ensembles](260522_Residual_Skill_Optimization_Text_to_SQL_Ensembles.md) · 260522
- **next** [VeriPIE: Checkable Query Plans and Evidence-Guided Selection for Text-to-SQL](261012_Paper_VeriPIE_Checkable_Query_Plans_And_Evidence_Guided_Selection_For_Text_To_SQL.md) · 261012 — both select among SQL candidates by deterministic verification over a distinguishing database; VeriPIE adds a Lean-type-checked query plan and evidence-guided selection
- **next** [BASIL-W: Scope-Aware Evidence for Text-to-SQL Selection](261126_Paper_BASIL_W_Scope_Aware_Evidence_For_Text_To_SQL_Selection.md) · 261126 — DPC builds a distinguishing database to make the evidence decisive; BASIL-W keeps the cached observations and certifies what each one covers before an absence claim may rest on it
- **peer** [SIRIUS-SQL: Anchoring Multi-Candidate Text-to-SQL in Execution Feedback](260531_SIRIUS_SQL_Anchoring_Multi_Candidate_Text_To_SQL_In_Execution_Feedback.md) · 260531
- **see also** [CAPER: Clause-Aligned Process Supervision for Text-to-SQL](260602_CAPER_Clause_Aligned_Process_Supervision_Text_to_SQL.md) · 260602
