# Cost-Aware Optimization for Agentic Query Execution

**Source** arXiv preprint · 2026-06-02 · [original](https://arxiv.org/abs/2606.03152) · Lunyiu Nie (UT Austin), Yilin Xia (UIUC), Yiren Liu (UIUC), Christopher Jermaine (Rice University), Swarat Chaudhuri (UT Austin) (single version, v1 — no revision, no supersession)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Classical query optimization searches among algebraically equivalent plans that differ only in cost.
**Where [Both Ends Count (260225)](260225_Both_Ends_Count_Text_to_Big_SQL.md) made the cost/latency of Big Data environments visible as evaluation metrics (VES*/VCES), this paper elevates that cost into an optimization target and, with EnumGRPO, jointly optimizes cost-quality over operator placement and planning⇄execution interleaving to achieve roughly a 317x cost reduction.**
But once LLM-backed operators appear, this assumption breaks — an operator's placement, ordering, and granularity *simultaneously* determine dollar cost and answer quality, and the right choice is often revealed only at runtime. This paper formalizes this setting as **agentic query execution**: a query execution paradigm in which agent-based planning is interleaved with execution and agent workflow optimization becomes the counterpart of classical query optimization. It then presents **EnumGRPO**, a self-improving optimizer. In the learning stage, EnumGRPO enumerates query plans over decisions such as execution paradigm, operator type, operator placement, selectivity scope, and projection width, and through in-context reinforcement learning distills quality-cost feedback into reusable planning heuristics. On SWAN's four databases, EnumGRPO achieves 35.4% execution accuracy at an LLM-operator cost of $0.011 per query, attaining roughly a 317x cost reduction and an 18% relative answer-accuracy improvement over the hybrid query baseline.

## Progression
- **prev** [Both Ends Count! Just How Good are LLM Agents at "Text-to-Big SQL"?](260225_Both_Ends_Count_Text_to_Big_SQL.md) · 260225
- **peer** [Demonstrating GenDB: Instance-Optimized and Customized Query Processing Code Generation via LLM Agents](../dba_agent/260722_Paper_Demonstrating_GenDB_Instance_Optimized_And_Customized_Query_Processing_Code_Generation_Via_LLM_Agents.md) · 260722 · [BAP-SQL: Budget-Aware Observation Planning for Agentic Text-to-SQL](260803_Paper_BAP_SQL_Budget_Aware_Observation_Planning_For_Agentic_Text_To_SQL.md) · 260803
