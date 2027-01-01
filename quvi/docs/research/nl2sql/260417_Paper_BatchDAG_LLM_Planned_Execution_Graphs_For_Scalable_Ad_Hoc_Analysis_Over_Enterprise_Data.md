# BatchDAG: LLM-Planned Execution Graphs for Scalable Ad-Hoc Analysis Over Enterprise Data

**Source** arXiv preprint · 2026-04-17 · [original](https://arxiv.org/abs/2607.18241) · Anupreet Walia (Brevian.ai)
**Difficulty** L2 · **Verdict** CORE
_(Note: the arXiv identifier `2607.*` is inconsistent with the abstract page's listed v1 date of 17 Apr 2026; the URL nonetheless resolves to this exact paper — single version, no revision, so no supersession issue.)_

## Abstract
LLMs handle a single hard document or a single hard query well, but collapse on **exhaustive cross-entity analytical questions** over enterprise-scale data ("for every customer, find X and compare it to Y") — three failure modes compound: context overflow, loss of per-entity attribution, and linear latency from sequential tool calls. BatchDAG's answer is to make the *execution plan itself* the LLM's output: the model emits a **typed directed acyclic graph** whose nodes are SQL queries, semantic searches, in-memory transforms, parallel fan-outs, and single-shot analyses, and a **deterministic engine** evaluates that graph with topological-wave parallelism and structured JSON dataflow between nodes. The key optimization is **entity-aware batching** — grouping rows by logical entity before fan-out — which cuts LLM calls by up to **47×**. The paper is explicit that this is *not* primarily an accuracy claim over hand-tuned pipelines; it is an **orchestration-layer** claim: one system that generates the appropriate execution strategy from natural language, replacing a family of hand-engineered workflows. In production at Brevian.ai it answers queries over 50,000+ meetings in under 60 seconds at $0.02–$0.24 per query.

## Progression
- **prev** [Robust Text-to-SQL Generation with Execution-Guided Decoding](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) · 180709
- **next** [PExA: Parallel Exploration Agent for Complex Text-to-SQL](260424_PExA_Parallel_Exploration_Agent_Complex_Text_to_SQL.md) · 260424
- **next** [DecoSearch: Complexity-Aware Routing and Plan-Level Repair for Text-to-SQL](260616_Paper_DecoSearch_Complexity_Aware_Routing_And_Plan_Level_Repair_For_Text_To_SQL.md) · 260616
- **next** [SQLConductor: Search-to-Policy Learning for Step-wise Text-to-SQL Orchestration](260622_Paper_SQLConductor_Search_To_Policy_Learning_For_Step_Wise_Text_To_SQL_Orchestration.md) · 260622
