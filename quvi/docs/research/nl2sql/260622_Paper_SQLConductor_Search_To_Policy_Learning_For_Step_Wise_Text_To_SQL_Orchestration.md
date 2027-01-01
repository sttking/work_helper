# SQLConductor: Search-to-Policy Learning for Step-wise Text-to-SQL Orchestration

**Source** arXiv preprint · 2026-06-22 · [original](https://arxiv.org/abs/2606.23537) · Yizhang Zhu, Zhangyang Peng, Boyan Li, Yuyu Luo (corresponding)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In complex database environments, text-to-SQL accuracy hinges on how sub-tasks such as schema linking, exploration, generation, and repair are composed (orchestration), yet existing multi-stage systems force a **fixed pipeline** uniformly onto every query and fail to adapt to intermediate results. SQLConductor turns this orchestration into a *learned step-wise policy*. The core idea is **search-to-policy learning** — offline, it explores candidate workflows per query with Monte Carlo Tree Search (MCTS) and uses stability estimation to select robust supervision (which action sequence reliably yields the correct answer), then distills those search results into a deployable policy. Training combines **stability-weighted supervised fine-tuning + curriculum reinforcement learning**. The result is a structure where sub-tasks become specialized actions and a small **orchestration policy** coordinates frozen, larger action models; it achieves **73.2% EX** on BIRD-Dev and shows strong generalization even on out-of-distribution datasets. Unlike plan-then-execute approaches that fix the workflow before execution, it dynamically selects the next action based on intermediate artifacts and feedback.

## Progression
- **prev** [BatchDAG: LLM-Planned Execution Graphs for Scalable Ad-Hoc Analysis Over Enterprise Data](260417_Paper_BatchDAG_LLM_Planned_Execution_Graphs_For_Scalable_Ad_Hoc_Analysis_Over_Enterprise_Data.md) · 260417
- **rival** [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211 — Search at inference (APEX) vs amortizing offline MCTS into a compact policy
- **rival** [DecoSearch: Complexity-Aware Routing and Plan-Level Repair for Text-to-SQL](260616_Paper_DecoSearch_Complexity_Aware_Routing_And_Plan_Level_Repair_For_Text_To_SQL.md) · 260616 — Training-free LLM-judger routing (DecoSearch) vs a learned step-wise orchestration policy
- **peer** [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506 · [Progress-SQL: Improving Reinforcement Learning for Text-to-SQL via Progressive Rewards](260605_Progress_SQL_Improving_RL_For_Text_To_SQL_Via_Progressive_Rewards.md) · 260605
