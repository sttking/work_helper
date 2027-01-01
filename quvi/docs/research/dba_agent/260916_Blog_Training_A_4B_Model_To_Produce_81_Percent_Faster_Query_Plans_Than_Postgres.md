# Training a 4B model to produce 81% faster query plans than Postgres

**Source** Rohan Bansal · 2026-09-16 · [original](https://rohanbansal.com/qorl) · Rohan Bansal (Recurse Center) · code [polyphilz/qorl](https://github.com/polyphilz/qorl)
**Difficulty** L4 · **Verdict** CORE

## Summary
- A Qwen 4B with LoRA, distilled from ~400 teacher trajectories, then trained with GRPO on measured speedup over Postgres, picks plans as pg_hint_plan hints through stats and candidate-evaluation tools.
- On JOB (trained on CEB, same IMDb DB), the model's own choice gives 1.40x geomean with 7 regressions in 339 runs; best measured of 15 candidates per query gives 1.81x, 68 of 113 faster, none slower.
- The bet is repeated analytic workloads, where optimizing once pays off over many runs; whether the policy only learned this one database is left open. Total cost about $1,200.

## Progression
- **prev** [Are LLM agents good at join order optimization?](260422_blog_databricks_llm_agents_join_order_optimization.md) · 260422 — same JOB benchmark and measure-and-feed-back loop; QORL trains a 4B policy with GRPO on measured speedup instead of prompting a frontier model
- **prev** [SEFRQO: A Self-Evolving Fine-Tuned RAG-Based Query Optimizer](250824_Paper_SEFRQO_A_Self_Evolving_Fine_Tuned_RAG_Based_Query_Optimizer.md) · 250824 — same recipe: a small model GRPO-trained on measured speedup through pg_hint_plan on the IMDb workloads (JOB, CEB); QORL adds candidate-evaluation tools and best-of-15 measured selection
- **prev** [Gen-DBA: Generative Database Agents](260123_Paper_Gen_DBA_Generative_Database_Agents.md) · 260123 — both post-train a 4B model to steer PostgreSQL through hints on JOB; Gen-DBA spreads one model over plans, cardinalities and layout, QORL trains one task and keeps the best measured candidate
- **peer** [Demonstrating GenDB: Instance-Optimized and Customized Query Processing Code Generation via LLM Agents](260722_Paper_Demonstrating_GenDB_Instance_Optimized_And_Customized_Query_Processing_Code_Generation_Via_LLM_Agents.md) · 260722
- **see also** [LASER: A Data-Centric Method for Low-Cost and Efficient SQL Rewriting based on SQL-GRPO](260408_Paper_LASER_A_Data_Centric_Method_For_Low_Cost_And_Efficient_SQL_Rewriting_Based_On_SQL_GRPO.md) · 260408
