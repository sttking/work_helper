# The Catalog Linked Database Diaries: On Freshness and Writes

**Source** dbt Labs · 2026-03-26 · [original](https://docs.getdbt.com/blog/catalog-linked-databases) · Anna Lee (Software Engineer) and Mila Page (Senior Software Engineer), dbt Labs
**Difficulty** L3 · **Verdict** CORE

## Summary

- A 500,000-table Iceberg benchmark finds cross-engine catalog federation breaks on **freshness**, not on query speed — reads are fast once data is visible.
- Auto-refresh runs about **2× longer than advertised** at scale; a trivial Databricks `INSERT` took up to **two days** to appear in Snowflake, and some tables got stuck.
- Catalog Linked Databases are recommended below **tens of thousands of tables** and where eventual consistency is acceptable — not for per-second synchronization.

## Progression
This bridges the **freshness beat** of **ON(blog)-7** into the federation-infrastructure side held by **ON(blog)-4**. The nearest prior on the freshness side is [「AI Can't Run on Untrusted Data: Why Agentic Analytics Requires Live Semantic Connectivity」](260311_blog_agentic_analytics_requires_live_semantic_connectivity.md), which argues *normatively* that an agent must read live data rather than a snapshot; on the federation-infrastructure side, [「Virtual Tables — Data Integration Architecture」](../competitors/palantir/260301_foundry_virtual_tables_architecture.md) declares a staleness bound the system may refuse to honor.

The claim-level delta is that **none of the priors measured at what estate size a live/federated catalog stops being live**, and this one quantifies it with a reproducible repo: a usable ceiling in the tens of thousands of tables, ~2× advertised refresh latency at scale, ~2× write degradation under metadata churn, and two-day propagation at 500k. It is *not* part of the dbt semantic-layer thesis series (260121 / 260205 / 260723 / 260817) — a different, engineering-empirical claim from the same organization — so the thesis-repetition cap does not apply. Census: `ON(blog)-7 DENSE n=16 +8/60d (last 2026-08-17)`, `ON(blog)-4 CLOSED n=8 +0/60d (last 2026-03-01)`. It extends ON(blog)-7's freshness sub-beat and, as a cross-line bridge supplying a measured boundary rather than a natural extension, is not saturation-demoted.

- **next** [Accelerating Semantic Views with Materializations](260812_Blog_Accelerating_Semantic_Views_With_Materializations.md) · 260812 — later entry on the same freshness beat, arguing the materialization side of the snapshot-vs-signal trade
- **empirical_backup** [AI Can't Run on Untrusted Data: Why Agentic Analytics Requires Live Semantic Connectivity](260311_blog_agentic_analytics_requires_live_semantic_connectivity.md) · 260311
