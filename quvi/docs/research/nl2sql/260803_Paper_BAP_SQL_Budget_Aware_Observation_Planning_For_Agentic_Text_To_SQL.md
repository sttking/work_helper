# BAP-SQL: Budget-Aware Observation Planning for Agentic Text-to-SQL

**Source** arXiv preprint · 2026-08-03 · [original](https://arxiv.org/abs/2608.02876) · Chong Peng, Pin Qian, Su Wang, Yihang Chen, Varun Sah (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only; the risk-estimator design, the runtime-shield implementation, and the ablation tables are unverified.

## Abstract

"Tool-using agents do not merely consume observations: **their actions determine what arrives next**." In agentic text-to-SQL a broad query can spend context and database work before any useful evidence appears, and **post-hoc compression cannot recover omitted rows or expended work** — the cost is already paid. BAP-SQL therefore treats **observation formation as a budget-control stage**: it **estimates query risk**, **rewrites the SQL when useful**, and **delegates hard limits to an independent runtime shield**. Across a general 4B backbone, the specialized **FINER-SQL 4B**, and a 7B backbone, BAP-SQL improves tight-budget success; on the primary **BIRD-derived** setting it gains **3.4 / 3.6 percentage points over matched SFT while using 4.5 / 5.0% fewer tokens**. Matched retraining and task-level transfer experiments associate the gain with **policy-visible planning and budget-sensitive rescue** rather than with the shield alone.

## Progression
- **rival** [Database Context Compression for Text-to-SQL on Real-World Large Databases](260626_Paper_Database_Context_Compression_Text_To_SQL_Real_World_Large_Databases.md) · 260626 — compresses what is given vs plans what the action causes to arrive
- **peer** [Cost-Aware Optimization for Agentic Query Execution](260602_Cost_Aware_Optimization_Agentic_Query_Execution.md) · 260602 · [Knowing When to Stop: Predicting Execution-Consistency Convergence in Text-to-SQL](260704_Paper_Knowing_When_To_Stop_Predicting_Execution_Consistency_Convergence_Text_To_SQL.md) · 260704
- **see also** [FINER-SQL: Boosting Small Language Models for Text-to-SQL](260505_FINER_SQL_Boosting_Small_Language_Models_Text_to_SQL.md) · 260505
