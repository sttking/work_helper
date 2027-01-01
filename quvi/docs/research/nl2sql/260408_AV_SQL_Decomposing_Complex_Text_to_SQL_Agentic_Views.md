# AV-SQL: Decomposing Complex Text-to-SQL Queries with Agentic Views

**Source** arXiv preprint · 2026-04-08 · [original](https://arxiv.org/abs/2604.07041) · Minh Tam Pham, Trinh Pham (Griffith University), Tong Chen, Hongzhi Yin (University of Queensland), Quoc Viet Hung Nguyen, Thanh Tam Nguyen (Griffith University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**At the point of connecting the active-exploration progression of [APEX-SQL (260211)](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) → [PExA (260424)](260424_PExA_Parallel_Exploration_Agent_Complex_Text_to_SQL.md) with the NL-9 schema-linking evolution, it reuses intermediate views via agentic CTEs ("agentic views") to achieve Spider 2.0 70.38%.**

In Text-to-SQL, handling complex queries over real-world databases with large schemas remains a hard problem. Providing the full schema exceeds the context window, and one-shot generation produces unexecutable SQL due to syntax errors and incorrect schema linking. To solve these problems, AV-SQL introduces the concept of "agentic views" — agent-generated CTEs (Common Table Expressions) that encapsulate intermediate query logic and filter relevant schema elements from a large schema. It consists of a 3-stage pipeline (rewriter agent → view generator agent → planner/generator/revisor agent) and achieves 70.38% execution accuracy on the Spider 2.0 benchmark, substantially exceeding the prior SOTA.

## Progression
- **prev** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324
- **prev** [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211
- **prev** [ReFoRCE: A Text-to-SQL Agent with Self-Refinement, Consensus Enforcement, and Column Exploration](250202_Paper_ReFoRCE_A_Text_To_SQL_Agent_With_Self_Refinement_Consensus_Enforcement_And_Column_Exploration.md) · 250202
- **next** [PExA: Parallel Exploration Agent for Complex Text-to-SQL](260424_PExA_Parallel_Exploration_Agent_Complex_Text_to_SQL.md) · 260424
- **see also** [ReViSQL: Achieving Human-Level Text-to-SQL](260320_ReViSQL_Achieving_Human_Level_Text_to_SQL.md) · 260320 · [EviLink: Multi-Path Schema Linking with Uncertainty-Guided Evidence Acquisition for Large-Scale Text-to-SQL](260528_EviLink_Multi_Path_Schema_Linking_Uncertainty_Guided_Evidence_Acquisition.md) · 260528
