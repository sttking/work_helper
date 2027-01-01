# Test-Time Optimization of Physical Query Plans with LLMs

**Source** VLDB 2026 Workshop (AIDB) · 2026-02-11 · [original](https://arxiv.org/abs/2602.10387) · Mehmet Hamza Erol (Stanford University), Xiangpeng Hao (University of Wisconsin-Madison), Federico Bianchi (TogetherAI), Ciro Greco, Jacopo Tagliabue (Bauplan), James Zou (TogetherAI / Stanford University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

DBPlanBench is a harness for Apache DataFusion. It intercepts the physical plan **after** DataFusion's own optimizer has run and serializes it to a compact JSON about 10× smaller than the raw dump. An LLM (GPT-5) returns **JSON Patch edits** rather than a new plan, and the patched plan runs natively. The evaluated edits are join reordering and swapping the hash-join build side. Both rest on the LLM's "semantic" cardinality estimates, for example inferring that a single-year filter on a century-scale date dimension is highly selective. An evolutionary search (PST-Evol, BoL-Evol; K=5 samples × T=4 steps) is compared with best-of-20 sampling. A candidate counts only if it executes and **returns the same output as the baseline**. The query suite is restricted to deterministic results, and the original plan is the fallback, so every reported speedup is ≥1× by construction.

On 240 GPT-5-generated queries over TPC-H and TPC-DS at SF3, median speedups are **1.10–1.12× (TPC-H) and 1.05–1.07× (TPC-DS)**. The widely quoted **4.78×** is the single best TPC-DS query. About 10% of queries see no gain, and speedups above 1.4× are rare. On canonical expert-written queries the medians are 1.156 (TPC-H), 1.085 (TPC-DS) and 1.228 (JOB), with 60–73% of queries improved. Kimi K2.5 gives a similar distribution. Against full-plan generation, patching produces a valid plan in 70% vs 54% of samples, at a median 8,492 vs 23,218 total tokens. Plans found at SF3 transfer to SF10, presented as a feasibility study. The search takes a median 9–12 minutes and pays back after roughly 2,000–3,250 executions. DataFusion has no ANALYZE-style histograms, so the authors cannot separate semantic reasoning from compensation for missing statistics.

**Engine-bound**: reading and re-executing an engine's internal physical plan is a DataFusion-specific lever. **Transfers**: editing the optimizer's plan with small patches instead of regenerating it, an output-equality gate with a baseline fallback, searching on a small scale factor before applying the result, and break-even arithmetic for repeated OLAP templates.

## Progression
- **next** [Are LLM agents good at join order optimization?](260422_blog_databricks_llm_agents_join_order_optimization.md) · 260422 — both search plans by executing candidates against the engine's own; DBPlanBench patches DataFusion's physical plan behind an output-equality gate, the Databricks agent edits join orders offline over 50 iterations
- **see also** [Diff-SQL: SQL Efficiency Optimization via Patch Generation and Constraint Alignment](260603_Paper_Diff_SQL_SQL_Efficiency_Optimization_Via_Patch_Generation_And_Constraint_Alignment.md) · 260603
