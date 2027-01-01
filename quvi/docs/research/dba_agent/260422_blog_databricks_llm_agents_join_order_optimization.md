# Are LLM agents good at join order optimization?

**Source** Databricks · 2026-04-22 · [original](https://www.databricks.com/blog/are-llm-agents-good-join-order-optimization) · Eric Liang, Ryan Marcus, Sid Taneja, Yuhao Zhang (Databricks × University of Pennsylvania)
**Difficulty** L3 · **Verdict** CORE

## Summary

- A Databricks–UPenn study puts the LLM out of the optimizer's hot path and into an offline DBA-style loop that proposes join orders and reads back measured runtime and subplan sizes.
- On the Join Order Benchmark it improves geometric-mean latency 1.288x, cuts P90 by 41% and beats the native optimizer on ~80% of queries — and beats oracle-perfect cardinality estimates too.
- The lesson is that LLMs are weak at synthesizing plans but strong at execution-feedback search, so an agent has room below NL2SQL at the execution-optimization layer.

## Progression
This post sits on the **execution-layer agent** progression line of the nl2sql collection. Where works like [Cost-Aware Text-to-SQL](../nl2sql/251226_Cost_Aware_Text_to_SQL_Cloud_Compute.md) addressed generation-time cost, this piece solves the **separate problem of plan exploration** with an LLM agent. Together with [Mining Query History to Build Better Semantic Models for AI (260423)](../nl2sql/260423_blog_snowflake_mining_query_history_semantic_models_ai.md), it shows the progression of filling out the NL2SQL pipeline as a 3-stage agent loop: (semantic model automation) → (NL→SQL) → (plan optimization).

- **prev** [Cost-Aware Text-to-SQL: An Empirical Study of Cloud Compute Costs for LLM-Generated Queries](../nl2sql/251226_Cost_Aware_Text_to_SQL_Cloud_Compute.md) · 251226
- **prev** [SEFRQO: A Self-Evolving Fine-Tuned RAG-Based Query Optimizer](250824_Paper_SEFRQO_A_Self_Evolving_Fine_Tuned_RAG_Based_Query_Optimizer.md) · 250824 — shares an author (Marcus) and the anytime loop over a repeated query; the Databricks agent prompts a frontier model offline instead of training a hint model
- **prev** [Test-Time Optimization of Physical Query Plans with LLMs](260211_Paper_Test_Time_Optimization_Of_Physical_Query_Plans_With_LLMs.md) · 260211 — both search plans by executing candidates against the engine's own; DBPlanBench patches DataFusion's physical plan behind an output-equality gate, the Databricks agent edits join orders offline over 50 iterations
- **next** [Mining Query History to Build Better Semantic Models for AI](../nl2sql/260423_blog_snowflake_mining_query_history_semantic_models_ai.md) · 260423
- **next** [Demonstrating GenDB: Instance-Optimized and Customized Query Processing Code Generation via LLM Agents](260722_Paper_Demonstrating_GenDB_Instance_Optimized_And_Customized_Query_Processing_Code_Generation_Via_LLM_Agents.md) · 260722 — agent searches plans inside a fixed engine vs agent generates the execution code
- **next** [Training a 4B model to produce 81% faster query plans than Postgres](260916_Blog_Training_A_4B_Model_To_Produce_81_Percent_Faster_Query_Plans_Than_Postgres.md) · 260916 — same JOB benchmark and measure-and-feed-back loop; QORL trains a 4B policy with GRPO on measured speedup instead of prompting a frontier model
- **rival** [SQL-RewriteBench: A Correctness-Gated, Full-Denominator Benchmark for Statement-Level SQL Rewriting [Experiment,Analysis & Benchmark]](260710_Paper_SQL_RewriteBench_Correctness_Gated_Full_Denominator_Benchmark_Statement_Level_SQL_Rewriting.md) · 260710 — statement-level rewriting with refusals counted vs plan-level join-order optimization scored by runtime
