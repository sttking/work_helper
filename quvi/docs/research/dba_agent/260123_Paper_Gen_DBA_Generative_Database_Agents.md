# Gen-DBA: Generative Database Agents

**Source** CIDR 2027 · 2026-01-23 · [original](https://arxiv.org/abs/2601.16409) · Yeasir Rayhan, Walid G. Aref (Purdue University)
**Difficulty** L3 · **Verdict** CORE
**Source access**: the Abstract rests on arXiv v3 (2026-12-07), the CIDR 2027 version, whose PDF is titled *Gen-DBA: Generative Database Agent*. v1 (2026-01-23, "Towards a Move 37 for Databases") was a vision paper with a different recipe and no implemented system.

## Abstract

The paper argues against the ML4DB **specialist paradigm**, in which one model serves each combination of task, engine, hardware, workload and objective. It proposes one generalist agent instead. Gen-DBA post-trains **Qwen3-4B-Instruct-2507** in three stages (Base-SFT → Tool-SFT → SimPO, LoRA rank 32) on 111,281 records spanning three tasks: plan choice (QO), Parquet storage layout (SLO) and cardinality estimation (CE). Training takes about 34 GPU-hours. A **database harness** gives the model tool calls. `PROBE` checks a schema fact or runs a cheap read-only query before a rewrite is allowed; in the worked example it confirms a non-null, RI-verified foreign key before a join is eliminated. `INJECT` turns a predicted plan into a hint set, and `MATERIALIZE` writes a layout. Training records are harvested passively from production (`OBSERVE`) or by running varied policies on staging (`EXEC`). Decoding is constrained by a schema-derived finite-state machine, so every emitted plan and layout is valid. Two training lessons: Base-SFT and Tool-SFT must stay separate stages, and mixing contradictory records degrades the whole mix.

On JOB (PostgreSQL 12.5, split 91 train / 22 test, latency includes planning), test-split gains are 1.1× at p50. For p99.5 the text gives both **1.6× and 3.5×**. A QO request costs 1.41 s at p50 on an A30, against PostgreSQL's 2.42 ms planning time. For layouts on DSB against a date-partitioned DEF_opt layout, geometric-mean speedups are 2.38× and 2.86× on PostgreSQL (SF10 and SF100) and 1.35× and 1.68× on DuckDB. The introduction instead cites 2.48×. For cardinality estimation over 2,304 unseen queries, p95 Q-error improves 54.4× (IMDb), 2,558× (TPC-H) and 2.02× (Baseball) over PostgreSQL. Only one hardware platform (Intel Skylake X) is exercised.

**Engine-bound**: plan injection and the training records are per engine (PostgreSQL, DuckDB; the mix also includes Umbra). **Transfers**: one model with an engine-neutral harness instead of a specialist model per task and engine. Another is checking a schema fact with a read-only probe before acting on it.

## Progression
- **prev** [Can Large Language Models Be Query Optimizer for Relational Databases?](250208_Paper_Can_Large_Language_Models_Be_Query_Optimizer_For_Relational_Databases.md) · 250208 — same plan-as-generation framing forced through hints on JOB; Gen-DBA folds plan choice into one 4B generalist with cardinality estimation and layout behind a tool harness
- **next** [Training a 4B model to produce 81% faster query plans than Postgres](260916_Blog_Training_A_4B_Model_To_Produce_81_Percent_Faster_Query_Plans_Than_Postgres.md) · 260916 — both post-train a 4B model to steer PostgreSQL through hints on JOB; Gen-DBA spreads one model over plans, cardinalities and layout, QORL trains one task and keeps the best measured candidate
- **see also** [DBAgent: An RL-Based Agent for Autonomous Database Operations and Maintenance](260807_Paper_DBAgent_An_RL_Based_Agent_For_Autonomous_Database_Operations_And_Maintenance.md) · 260807
