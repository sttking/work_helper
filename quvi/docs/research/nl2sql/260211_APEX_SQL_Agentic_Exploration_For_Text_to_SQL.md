# APEX-SQL: Talking to the Data via Agentic Exploration for Text-to-SQL

**Source** arXiv · 2026-02-11 · [original](https://arxiv.org/abs/2602.16720) · Bowen Cao, Wai Lam (**Chinese University of Hong Kong**), Weibin Liao (**Peking University**), Yushi Sun, Dong Fang, Haitao Li (**LIGHTSPEED**, Shenzhen) — code at `github.com/Tencent/APEX-SQL-Project`
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLM-based Text-to-SQL systems rely on **static schema representations** and therefore fail at resolving semantic ambiguity and scaling to large, complex databases. **APEX-SQL** proposes a paradigm shift from passive translation to active **agentic exploration** driven by a **hypothesis-verification loop**. In the schema linking stage, logical planning + dual-pathway pruning + parallel data profiling explore large schemas effectively; in the SQL generation stage, deterministic guidance + agentic exploration generate SQL while directly verifying against the data. It achieves BIRD **70.65%** and Spider 2.0-Snow **53.03%** (Pass@8 **68.44%**) — while also reducing token consumption versus prior work. ⚠️ The Snow figures are the **v2** values under an updated evaluation script; the 51.01 / 70.20 previously recorded here were v1 and are superseded.

## Progression
- **prev** [AutoLink: Autonomous Schema Exploration for Scalable Schema Linking](251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md) · 251121
- **prev** [SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation](250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md) · 250923 — Spider 2.0 chain: schema-connectivity fix -> hypothesis-verification active exploration 51.01
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — exploration-based scaling vs orchestrated scaling (Rich-Get-Richer), large Spider 2.0 lead
- **prev** [ReFoRCE: A Text-to-SQL Agent with Self-Refinement, Consensus Enforcement, and Column Exploration](250202_Paper_ReFoRCE_A_Text_To_SQL_Agent_With_Self_Refinement_Consensus_Enforcement_And_Column_Exploration.md) · 250202 — NL-4 precursor: ReFoRCE selective column probing (post-consensus deferral) -> APEX-SQL hypothesis-verification loop as the line's formal origin
- **next** [DIVER: Robust Text-to-SQL with Dynamic Interactive Value Linking and Evidence Reasoning](260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md) · 260212
- **next** [AV-SQL: Decomposing Complex Text-to-SQL Queries with Agentic Views](260408_AV_SQL_Decomposing_Complex_Text_to_SQL_Agentic_Views.md) · 260408
- **next** [PExA: Parallel Exploration Agent for Complex Text-to-SQL](260424_PExA_Parallel_Exploration_Agent_Complex_Text_to_SQL.md) · 260424
- **next** [LEAF-SQL: Level-wise Exploration with Adaptive Fine-graining for Text-to-SQL Skeleton Prediction](260510_LEAF_SQL_Level_Wise_Exploration_Adaptive_Fine_Graining_Skeleton_Prediction.md) · 260510
- **next** [TRUST-SQL: Tool-Integrated Multi-Turn Reinforcement Learning for Text-to-SQL over Unknown Schemas](260317_TRUST_SQL_Tool_Integrated_Multi_Turn_RL_Text_to_SQL.md) · 260317
- **rival** [SQLConductor: Search-to-Policy Learning for Step-wise Text-to-SQL Orchestration](260622_Paper_SQLConductor_Search_To_Policy_Learning_For_Step_Wise_Text_To_SQL_Orchestration.md) · 260622 — Search at inference (APEX) vs amortizing offline MCTS into a compact policy
- **see also** [SIRIUS-SQL: Anchoring Multi-Candidate Text-to-SQL in Execution Feedback](260531_SIRIUS_SQL_Anchoring_Multi_Candidate_Text_To_SQL_In_Execution_Feedback.md) · 260531
