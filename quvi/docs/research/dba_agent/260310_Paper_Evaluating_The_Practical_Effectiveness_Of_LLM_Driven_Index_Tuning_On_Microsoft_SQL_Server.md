# Evaluating the Practical Effectiveness of LLM-Driven Index Tuning on Microsoft SQL Server

**Source** PVLDB 19(12) · 2026-03-10 · [original](https://arxiv.org/abs/2603.09181) · Xiaoying Wang, Wentao Wu, Vivek Narasayya, Surajit Chaudhuri (Microsoft Research)
**Difficulty** L2 · **Verdict** CORE

## Abstract

The study pits GPT-5, chosen as the best of several models tried, against SQL Server's **Database Tuning Advisor (DTA)**, a cost-based tuner that searches index configurations through the optimizer's "what-if" API. It runs on SQL Server 2022. GPT-5 sees each query, its schema (existing indexes and view definitions included) and the estimated plan, and recommends non-clustered indexes. It is called five times per query, while DTA runs once. Results are scored on **actual execution time**, not estimated cost. The workloads are TPC-H SF10 plus four real customer workloads (26–587 GB) heavy in CTEs, views and hand-built indexes.

On single queries, the **best of five** GPT-5 answers matches DTA on about 67% of queries and is at least 20% faster on 31%. Those wins come where DTA was misled by its cost estimates. The LLM's configurations carry *higher* optimizer-estimated cost yet run faster; on one customer query DTA caused a nearly 10× slowdown while GPT-5 improved it about 60%. The **worst of five** often loses to DTA and can cause severe regressions. On multi-query workloads with an index budget K ∈ {5, 10, 20}, DTA is steadier, and GPT-5 wins on 2 of 5 workloads. On one workload, a query that dominates runtime gets a DTA-matching answer in about 50% of runs when tuned alone. With four queries in the prompt that falls below 5%, because the LLM spreads its attention instead of targeting the costly queries. Feeding GPT-5's indexes into DTA's candidate pool rarely helps, because DTA still selects by estimated cost. The multi-query change runs from +54.64% to −87.33% across workloads. Validating candidates by building and running them costs more than tuning itself, mostly in index creation. A deterministic rule-based tuner distilled from GPT-5's reasoning beats DTA on about 60% of the queries where GPT-5 had won.

**Engine-bound**: the what-if API, DTA and SQL Server's non-clustered/covering-index semantics. **Transfers**: the gap between best and worst of N makes validation mandatory, a cost-based selector discards an LLM's good candidates exactly when the cost model is the problem, and workload prompts need the costly queries chosen first.

## Progression
- **prev** [LLMIA: An Out-of-the-Box Index Advisor via In-Context Learning with LLMs](250310_Paper_LLMIA_An_Out_Of_The_Box_Index_Advisor_Via_In_Context_Learning_With_LLMs.md) · 250310 — both find estimated cost misleading; the SQL Server study scores GPT-5 against DTA on actual execution time and shows the best-of-5 vs worst-of-5 spread that makes validation mandatory
- **see also** [Leveraging Query Optimizers to Verify the Soundness of LLM-based Query Rewrites for Real-World Workloads, and More!](260118_Paper_Leveraging_Query_Optimizers_To_Verify_The_Soundness_Of_LLM_Based_Query_Rewrites_For_Real_World_Workloads_And_More.md) · 260118
