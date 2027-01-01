# Conversational Analytics API — known limitations, quotas, and the pre-execution cost gate

## Overview
- **Vendor**: Google Cloud
- **Product**: Conversational Analytics API — data agents
- **Subsystem**: operational-limits
- **Doc URL**: https://docs.cloud.google.com/gemini/data-agents/conversational-analytics-api/known-limitations — with [Quotas and limits](https://docs.cloud.google.com/gemini/data-agents/conversational-analytics-api/quotas) and [Manage BigQuery costs](https://docs.cloud.google.com/gemini/data-agents/conversational-analytics-api/manage-costs)
- **Captured at**: 2026-08-21
- **Topics**: 500 GB scan limit, 3 MB DataResult truncation, 8192-token MAX_TOKENS, O(100k) row reasoning ceiling, per-source row caps, big_query_max_billed_bytes, dry-run cost estimate, per-project quotas, retry budget

## Summary
The page a competitor's engineer reads before a PoC, and it is unusually specific. The envelope, verbatim where quoted:

**Data volume.** BigQuery data queries are limited to **500 GB of bytes processed**. **DataResult** is capped at **3,000,000 bytes**, *"which keeps as many full rows as possible within this size constraint."* Model output is capped at **8,192 tokens**, and *"querying large amounts of data can return a `MAX_TOKENS` error."* Reasoning is stated to handle *time complexities up to* **O(100k) rows**. Per-source row caps: **Looker 5,000 rows per query**; **AlloyDB, Cloud SQL (MySQL/PostgreSQL), Spanner 1,000 rows per query**.

**Behavior.** A maximum of **3 automatic retry attempts** per failed query, *skipped for authentication and permission errors*. One visualization per question; predictions, forecasting and anomaly detection questions are not supported; charts with tooltips are *"partially supported and may exhibit unexpected behavior."* The `QueryData` method *"does not support BigQuery or Looker data sources."* BigQuery's flexible column names are unsupported, and structs are supported but *"may sometimes fail."* On databases, agents use the **user's credentials**, and table selection *"isn't a security setting."*

**Quotas.** 10 QPS (600 QPM) per project and 10 QPS per user per project. **Chat requests are the restrictive path: 30 QPM per project and 30 QPM per user per project, with each chat request counting as 8 quota units rather than 1.** AlloyDB/Cloud SQL/Spanner: 50 QPM per project.

**Cost gate.** `big_query_max_billed_bytes`, set in the agent's `published_context` or `staging_context`, is a per-query ceiling: *"Before the agent runs a query, it performs a trial run to estimate the cost,"* and if the estimate exceeds the ceiling *"the query fails without incurring a charge."* **Per-agent quotas are not supported** — *"Setting quotas for individual agents isn't supported"* — so the documented practice is to *"first isolate the agent in its own dedicated project"* and apply project- or user-level quotas there. Job labels for per-agent tracking are unsupported, and all of this applies *"only to projects that use on-demand billing and not to projects that use slot reservations."*

## Snapshot context
The third of the [Conversational Analytics API](260821_conversational_analytics_api_overview.md) batch, captured because the two questions an on-premise buyer actually asks a data agent — *what will it do to my database* and *what happens when the answer is big* — are answered on this page and nowhere else in the vendor's material. Read against `docs/spec/query_guard_and_predict_timeout.md` and `docs/spec/nl2sql_runtime.md` rather than against any competitor's marketing surface.

## Key Insights

### ⭐ The truncation rule is a byte prefix
`DataResult` is capped at 3,000,000 bytes and *"keeps as many full rows as possible within this size constraint."* Rows are kept whole — the cut is between rows, not inside one — but which rows survive is decided by where the budget runs out. That is a **head**, and the tail of an ordered or grouped result is what falls off it.

### The reasoning ceiling is published as a complexity class
*"O(100k) rows"* is an unusual thing for a vendor to print. It is a statement that the agent's reasoning degrades with result size, independent of any hard cap — and it sits beside the note that *"querying large amounts of data can cause reduced reasoning accuracy in data agents."*

### The cost gate is a dry run, and BigQuery makes it cheap
The gate is one call immediately before execution, and its predicate is *bytes the query will scan*, estimated by BigQuery's own trial run. Over-budget queries *"fail without incurring a charge."* The mechanism exists because the engine offers a free, exact pre-execution cost estimate.

### Cost control has no per-agent axis
No per-agent quota, no per-agent job labels. The unit of cost governance is **the project**, so the documented answer to "cap this agent" is "give this agent its own project." An agent's blast radius is managed by cloud-account topology.

### A chat request costs 8× a plain request
The quota accounting says what the vendor knows about its own workload: conversational turns are the expensive path, and they are metered eight times heavier than the API's other calls.

### The honest-limitation list is genuinely honest
`QueryData` not supporting BigQuery or Looker, flexible column names unsupported, structs that *"may sometimes fail,"* tooltips *"partially supported"* — these are the kind of statements most vendors leave out. Worth noting when judging the rest of Google's material for reliability.

## Practical Takeaways
- Every number here is a comparison point a buyer can check without a benchmark. Published limits are a competitive surface; a buyer compares what is written down where they can reach it.
- "Keeps as many full rows as possible" is the industry-standard truncation rule. Whether it is the right rule for a *comprehension* surface is a concrete disagreement, not a philosophical one — the other side is at `docs/spec/nl2sql_runtime.md`.
- A pre-execution gate whose predicate is bytes-scanned is only available to a vendor who owns the engine. Anyone reading a customer's DBMS has to build a different predicate — `docs/spec/query_guard_and_predict_timeout.md` holds one.
- "Isolate the agent in its own project" is a real operational cost of the cloud-native shape, and it is not available at all inside a customer's fixed-capacity on-prem estate.

## Related Posts
- [Conversational Analytics API overview](260821_conversational_analytics_api_overview.md)
- [Authored context for BigQuery data agents](260821_bigquery_data_agent_authored_context.md)
- [Create and manage a Genie Agent (Databricks)](../databricks/260814_genie_agent_setup.md)

## Competitive read

**(1) ⭐ The data result is truncated to a 3 MB prefix, and model output errors at 8,192 tokens.** Rows are kept whole, but the cut is a head: the tail of a `GROUP BY` or ordered result — the last group, a total row — is what falls off, and a model summarizing from a head-only sample writes a plausible wrong summary without knowing anything was cut. The question: what shape the LLM-facing sample takes when a result is large — a head prefix, or head plus tail with an explicit omitted-row count — and whether the response contract itself ever truncates. A claim about the shape of the sample, rather than about accuracy, is one a technical audience can check when both rules are written down. → `docs/spec/nl2sql_runtime.md`.

**(2) ⭐ One gate, called once, immediately before the query reaches the database — and its predicate is *bytes this will scan*, answered exactly and free because Google owns BigQuery.** The predicate is available only to a vendor who owns the engine; on a customer's Oracle or SQL Server there is no free cost oracle to ask, so a gate there has to rest on something measured rather than estimated. **State this as an entailment of running on someone else's DBMS, not as a preference**: the vendor who owns the engine gets the cheap predicate, and the one who does not has to measure. The question: what predicate a pre-execution gate uses, how the set it judges against is maintained, and whether it is on by default. → `docs/spec/query_guard_and_predict_timeout.md`.

**(3) At the ceiling, Google's published behavior is truncation and error** — 3 MB, 8,192 tokens, 1,000 rows on an operational database, degraded reasoning past O(100k) rows — and none of it tells the user which extraction hit which budget. It is the same argument as (1) in a different place. Every product has a ceiling; the question is whether the user is told it was hit — a silent prefix, or a refusal that names which extraction exceeded the budget and at how many rows, with nothing partial returned. Against a competitor whose published behavior is a silent prefix, **"refuse and say why" is a position, not an apology for a missing feature** — and it should be sold in that order. → `docs/spec/federation.md`, `README.md`.

**(4) Blast-radius control is billing topology, and the customer sets it before anything runs.** Per-query byte ceiling, project isolation, project- and user-level quotas — all configurable by the customer in advance. None of that exists on-prem, where the customer's currency is not dollars per scanned byte but **their database being held** — the same buyer fear in a different unit. For a buyer who has just been asked to point an LLM at their production warehouse, a knob they can set themselves has value that a system behavior they cannot see or set does not. `Q?: is there a blast-radius control the customer can see and set before anything runs, and what is its unit on-prem?` Worth a question rather than a change. → `docs/spec/query_guard_and_predict_timeout.md`.

**(5) Something to copy, cheaply.** Google publishes its limits. This directory has repeatedly found that a published number is what a buyer compares, and [the Denodo capture](../denodo/260821_ai_sdk_evaluator_benchmark.md) already recorded the same lesson about a public per-domain accuracy table set against an academic leaderboard standing. Limits are the easier half to publish, because unlike accuracy they need no experiment — only a decision to write them down. `Q?: are the counterpart limits (result size, row budget, retry bound) written down anywhere a buyer can reach?` → `README.md`.
