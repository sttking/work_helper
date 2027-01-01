# PExA: Parallel Exploration Agent for Complex Text-to-SQL

**Source** arXiv preprint · 2026-04-24 · [original](https://arxiv.org/abs/2604.22934) · Tanmay Parekh (**UCLA**) · Ella Hofmann-Coyle, Shuyi Wang, Sachith Sri Ram Kothur, Srivas Prasad, Yunmo Chen (**Bloomberg**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**As the next step in the active-exploration progression where [APEX-SQL(260211)](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) reached Spider 2.0 51.01% via a hypothesis-verification loop, this work decomposes a query into atomic SQL test cases and runs them in parallel, pushing accuracy to 70.2%.**

LLM-based text-to-SQL agents are frequently stuck at the latency-performance trade-off — raising accuracy increases latency, and vice versa. PExA reframes query generation through the lens of software test coverage: it decomposes the original query into a bundle of simple atomic SQL test cases and runs them in parallel to secure semantic coverage. Once enough information has been gathered, it uses the explored test-case SQL as grounding to generate the final SQL in a single shot. Its main table reports **Spider 2.0 Snow EX 45.7 / Lite\* EX 46.6** (SOTA against Spider-Agent, ReFoRCE, Chat2DB, AgenticData) at **equal wall-clock time** to sequential baselines; the widely-quoted **70.2%** is a separate figure from *"updated evaluation metrics at submission (November 2025)"*, not from that table.

## Progression
- **prev** [AV-SQL: Decomposing Complex Text-to-SQL Queries with Agentic Views](260408_AV_SQL_Decomposing_Complex_Text_to_SQL_Agentic_Views.md) · 260408
- **prev** [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211
- **prev** [BatchDAG: LLM-Planned Execution Graphs for Scalable Ad-Hoc Analysis Over Enterprise Data](260417_Paper_BatchDAG_LLM_Planned_Execution_Graphs_For_Scalable_Ad_Hoc_Analysis_Over_Enterprise_Data.md) · 260417
- **next** [LEAF-SQL: Level-wise Exploration with Adaptive Fine-graining for Text-to-SQL Skeleton Prediction](260510_LEAF_SQL_Level_Wise_Exploration_Adaptive_Fine_Graining_Skeleton_Prediction.md) · 260510
- **peer** [ReFoRCE: A Text-to-SQL Agent with Self-Refinement, Consensus Enforcement, and Column Exploration](250202_Paper_ReFoRCE_A_Text_To_SQL_Agent_With_Self_Refinement_Consensus_Enforcement_And_Column_Exploration.md) · 250202
