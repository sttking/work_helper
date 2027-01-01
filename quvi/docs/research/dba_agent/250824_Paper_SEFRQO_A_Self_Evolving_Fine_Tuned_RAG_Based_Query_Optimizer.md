# SEFRQO: A Self-Evolving Fine-Tuned RAG-Based Query Optimizer

**Source** SIGMOD 2026 (PACMMOD 3(6)) · 2025-08-24 · [original](https://arxiv.org/abs/2508.17556) · Hanwen Liu, Qihan Zhang, Ibrahim Sabek (University of Southern California), Ryan Marcus (University of Pennsylvania)
**Difficulty** L3 · **Verdict** CORE

## Abstract

SEFRQO has an LLM write **pg_hint_plan hints** for PostgreSQL: full-plan hints naming scan types, join types and a `Leading` join order. It is trained offline and then improved online. Offline, SFT on hints extracted from PostgreSQL's own `EXPLAIN ANALYZE` plans for JOB teaches the hint format. **QGRPO** (GRPO) then executes each sampled hint and rewards `tanh(ln(t_default / t_hint))`, the measured speedup over the unhinted plan. Online, a vector database stores execution records. Each prompt carries the k most similar queries (by an embedding of the SQL text) with their plans, the query's cardinalities and selectivities, PostgreSQL's default plan, and **the best hint found so far for this same query, with its gain**. The stored record is replaced whenever a run beats it, and each query is re-run for 50 iterations.

The models are Llama3.1 3B and 8B, trained on JOB only. **The abstract's "up to 65.05% and 93.57%" are *filtered* gains**, counted only over queries that got faster. Overall gains are 60.04% on CEB (LS8B, against Balsa 37.57% and Bao 22.60%) and at best 40.10% on the unseen Stack workload. That is below Bao (76.90%) and Balsa (67.17%), both trained on Stack itself. The LLM-based LLMSteer reaches 45.14% overall on CEB. On TPC-DS with o3-mini, 28 of 99 queries take new plans, for a 13.28% overall gain. On MySQL, a hint translator that keeps only the join order gives 26.28%. Inference costs about 236 ms per hint for LS3B on an A6000, so the target is OLAP, not OLTP.

**Engine-bound**: the hint grammar is pg_hint_plan's, and on MySQL only the join order survives. **Transfers**: execution history kept as retrievable memory, which turns a repeated query into an anytime search, and a reward taken from measured latency ratios. Another is the "homogeneous rate" metric: an invalid hint silently falls back to the default plan, so a failure looks the same as copying the engine's own plan. A journal extension, SEFRQO-Plus (The VLDB Journal 35(6), 2026), exists and was not read for this digest.

## Progression
- **prev** [Can Large Language Models Be Query Optimizer for Relational Databases?](250208_Paper_Can_Large_Language_Models_Be_Query_Optimizer_For_Relational_Databases.md) · 250208 — same pg_hint_plan lever and runtime-chosen targets; SEFRQO replaces imitation plus DPO with GRPO on measured speedup and retrieves each query's best hint so far
- **next** [Are LLM agents good at join order optimization?](260422_blog_databricks_llm_agents_join_order_optimization.md) · 260422 — shares an author (Marcus) and the anytime loop over a repeated query; the Databricks agent prompts a frontier model offline instead of training a hint model
- **next** [Training a 4B model to produce 81% faster query plans than Postgres](260916_Blog_Training_A_4B_Model_To_Produce_81_Percent_Faster_Query_Plans_Than_Postgres.md) · 260916 — same recipe: a small model GRPO-trained on measured speedup through pg_hint_plan on the IMDb workloads (JOB, CEB); QORL adds candidate-evaluation tools and best-of-15 measured selection
