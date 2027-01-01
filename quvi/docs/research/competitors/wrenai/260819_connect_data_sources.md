# Connect your database — connectors and the one-project-one-source binding

## Overview
- **Vendor**: Wren AI
- **Product**: Wren AI OSS
- **Subsystem**: connectors
- **Doc URL**: https://docs.getwren.ai/oss/guides/connect
- **Captured at**: 2026-12-10
- **Topics**: connectors, connection profiles, wren_project.yml, project binding, singular data_source, absence of federation, marketing "22+ sources"

## Summary
Connection is by **profile**, bound into the project: binding "writes `profile: my-db` and `data_source: <ds>` into `wren_project.yml`", and **"once a profile is bound to a project, every CLI command and SDK call uses it."** Both keys are singular.

Connectors named on this page: **DuckDB (included), PostgreSQL, MySQL, Doris, StarRocks, BigQuery, Snowflake, ClickHouse, Trino/Presto, SQL Server, Databricks, Redshift, Oracle, Athena, Spark** — fifteen, Doris and StarRocks installed through the `mysql` extra. The page's source in the repo (`docs/core/guides/connect.md` @ `ecd593ed6`, 2026-12-10) adds **Apache Pinot** (`pinot`) as a sixteenth, with `PINOT` in the manifest's `dataSource` enum; the live page did not yet carry it when re-fetched on 2026-12-10. Elsewhere the vendor markets "22+ sources."

**No federation, multi-source querying, or cross-database join is described anywhere on this page.** No row limits, size caps, or materialization/caching behaviour are stated either.

> ✅ **Verification condition met (2026-08-20) — the OSS half is now settled, and it holds.** Read (1) below made the claim conditional and named what would settle it: *"a multi-source project example, a cross-source join in the MDL reference, or the relevant code in `Canner/WrenAI`."* The code was checked (local clone `~/src/ref/WrenAI`, `main` @ `2e87902e`, 2026-08-19) and it resolves in three independent places:
>
> 1. **The manifest schema is single-source by construction.** `core/wren-core-base/manifest-macro/src/lib.rs` declares `pub data_source: Option<DataSource>` as a **top-level field of `Manifest`** — one per compiled MDL, not per model — and `DataSource` is a **dialect enum** (`BigQuery`, `Clickhouse`, `Trino`, `MSSQL`, `MySQL`, `Doris`, `Postgres`, `Snowflake`, `Datafusion`, `DuckDB`, …), i.e. the target the engine translates Wren SQL *down to*, not a registry of attached connections. There is no schema slot in which a second source could be named.
> 2. **The vendor says so in its own SDK docs.** `docs/core/sdk/langchain.md:180` and `docs/core/sdk/pydantic.md:201`, verbatim: **"Cross-project joins must happen in Python, not in SQL — each project has its own MDL and connection."** The stated remedy is to build one toolkit and one agent per project and *"federate in Python — pass IDs / aggregates between agents."* Those four SDK/README lines are the **only** occurrences of the string "federat" anywhere in the repository.
> 3. **The dialect binding is enforced, not conventional.** `sdk/wren-langchain/README.md`: if `wren_project.yml` names a `data_source:` and the chosen profile's `datasource:` differs, *"the connection will fail — the project's MDL is built against one specific dialect,"* with the recommended pattern stated as **"one Wren project per database."**
>
> So for OSS the claim can now be made at full strength: **Wren does not execute cross-source joins; the semantic layer is compiled against exactly one dialect, and multi-source work is pushed up to the caller's Python.** Delegating to Trino (below) remains the escape hatch, which is federation performed by the source. **Scope, as always:** this is the free tier. Whether the commercial product federates is *not* answered by any of this — see [Commercial tier](260820_commercial_agentic_mode.md) and the open item in [competitors/AGENTS.md](../AGENTS.md).

> 🔁 **Reframe (2026-08-20) — "does not federate" was the wrong axis, and the right one is sharper.** Prompted by re-reading the vendor's thesis posts ([*The End of the Great Centralization*](https://www.getwren.ai/post/the-end-of-the-great-centralization-why-the-future-of-enterprise-data-is-distributed), 2025-11-25; [*The Future is a Data Fabric and Mesh, Woven by AI Agents*](../../ontology/260109_Blog_future_data_fabric_mesh_woven_ai_agents_wren_ai.md), 2026-01-09) against the code above. The two do **not** contradict each other, and reading them as a contradiction is the reader's error, not the vendor's.
>
> **Wren's SDK instruction is the blog's pattern, relocated.** *"Cross-project joins must happen in Python… federate in Python — pass IDs / aggregates between agents"* is not a refusal to do ephemeral joins. It **is** the ephemeral join — extract per source, join outside the source, dissolve — with the join placed in the **caller's agent runtime** instead of the engine. The blog says integration should be composed at question time and thrown away; the SDK says exactly that and hands you the loop. So the honest statement is not *"Wren doesn't federate"* but **"Wren does not federate *in the engine*, by design, and pushes the join up to the agent."**
>
> **The constraint that forces it is Wren's own storage invariant.** The positioning page states *"Wren AI does not store rows. Your warehouse keeps storing rows."* ([stack position](260819_stack_position.md)). But **a cross-source join without pushdown requires somebody to hold both sides at once.** A vendor who will not hold rows has only two options: push the join down to a source that can (Trino, below), or push it up to whoever will (the caller's Python). Wren offers both. The absence is therefore **entailed by a stated commitment**, not an unfinished feature — which is a much stronger and more defensible position than the archive first recorded, and it should be described that way.
>
> **The question the storage invariant decides is who absorbs the row-holding.** The blog's *"retrieves the data, joins it, answers the question, and then dissolves the connection"* needs somebody to hold both sides for the life of one question: the source (pushdown to Trino), the caller's program, or the product's own process, query-scoped. Holding rows transiently is what shipping the join costs, and the axis is not thesis vs no-thesis but who pays that cost. → `docs/spec/federation.md`.
>
> **What a Python hand-off carries is whatever the caller wrote, and that is the whole delta.** A `pandas.merge` in the caller's script has no row budget, no type conformance across dialects, no lineage across the extract/assemble seam, no declared join keys and no refusal unless the programmer adds each one; Wren's *"pass IDs / aggregates between agents"* is the hand-rolled form of a semi-join reduction. The pattern is shared and public; the question is whether a **contracted, bounded, refusable** execution of it exists anywhere below the caller — that, not the pattern, is what is scarce. Same relocation of scarcity as read (3) below, on firmer ground. → `docs/spec/federation.md`.
>
> ⚠️ **Still tier-scoped.** All of this is OSS. Whether the commercial product moves the join into the engine — and where it would then put the rows — is unprobed.

> 🔬 **What "federate in Python" concretely is (2026-08-20, repo).** Not pandas — Wren prescribes no join library. `WrenToolkit.query(sql, limit=None)` returns a **`pyarrow.Table`** (`sdk/wren-langchain/src/wren_langchain/_toolkit.py:61`, same in `wren-pydantic`), so the caller picks the substrate; Arrow goes zero-copy into DuckDB or Polars, which means **the natural implementation of Wren's own federation story is an embedded DuckDB in the caller's process.** → `docs/spec/federation.md`.
>
> **The sharper finding is who is allowed to do it.** The **LLM-facing** tool `wren_query` is hard-capped: `MAX_QUERY_ROWS = 1000`, default `limit=100`, and the docstring reads *"Hard cap is 1000 rows — beyond that, aggregate in SQL instead."* Its stated rationale is defensive against the model, not a capacity claim — *"a runaway `limit` value (typo, hallucinated huge number) would still balloon memory."* The **uncapped** path is the direct API, and the comment says why in one line: **"Direct API (`toolkit.query`) keeps no cap on purpose; that's a Python-programmer surface."**
>
> So at OSS, **the agent cannot compose the ephemeral join — a human's program does.** The blog's autonomous Data Steward that *"dynamically constructs a federated query"* is not reachable through the agent tool surface; through it you get ≤1000 rows per call and an instruction to pre-aggregate. Wren caps the agent and trusts the programmer, and the cap is a guard against hallucinated arguments rather than a contract about what the infrastructure can honestly hold. The question: which party authors the cross-source statements, and whether the bound on that path is a guard against the model's arguments or a fetch-time budget measured against the holding engine's real capacity. → `docs/spec/federation.md`.

## Snapshot context
The mechanical explanation for the neutrality recorded in [Position in the data stack](260819_stack_position.md), and the primary-source test of the "Ephemeral Joins" claim in the vendor's [data fabric/mesh blog post (260109)](../../ontology/260109_Blog_future_data_fabric_mesh_woven_ai_agents_wren_ai.md).

## Key Insights

### The binding
One project → one profile → one `data_source`, applied to every CLI command and SDK call. Nothing on the page describes attaching a second source to a project or resolving a query across two.

### The claim that runs the other way — and why it does not settle it
The [Why Wren?](https://docs.getwren.ai/oss/concepts/why_wren) page addresses the reader who *"quer[ies] **many sources** … and want[s] one governed surface across them"* and the comparison table lists *"governed execution across 22+ sources."* Read carefully, this asserts **breadth of supported source types**, not **joining across them in one question**. Neither page states cross-database join execution.

### Trino is on the list, which is its own answer
Trino/Presto is a federation engine. A customer wanting cross-source joins can point Wren at Trino and let *Trino* federate. That is a legitimate architecture — and it is **delegating federation to the source**, not performing it.

### Unresolved, and named as such
Wren AI **Cloud** markets bringing HubSpot, Airtable and Google Sheets into "a unified view," which may involve ingestion rather than federation, and Cloud may differ from OSS. This document covers OSS only.

## Practical Takeaways
- Connector breadth and federation are different capabilities and vendors' marketing language routinely blurs them; "across N sources" almost always means the former.
- Binding one source per project is a real simplification — dialect, credentials and profile promotion all collapse to a single case.
- Where a product lists a federation engine among its connectors, check whether federation is a feature or a delegation.

## Related Posts
- [Position in the data stack](260819_stack_position.md)
- [Architecture](260814_architecture.md)
- [Foundry Virtual Tables architecture](../palantir/260301_foundry_virtual_tables_architecture.md)

## Competitive read

Five vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

⭐ **The single most consequential competitive fact in this batch — and the one most likely to be wrong, so it is recorded with its verification conditions attached.**

(1) **The claim, stated at the strength the evidence supports.** As of capture, **no examined Wren OSS documentation page describes executing a join across two different data sources**, and the project binding is singular in both keys. The claim is *not* "Wren cannot federate" — it is that federation is undocumented and the documented binding is one-to-one. What would settle it: a multi-source project example, a cross-source join in the MDL reference, or the relevant code in `Canner/WrenAI`. ~~**Do not assert this outward until one of those is checked.**~~ **Checked 2026-08-20 — see the verification block above. For OSS the claim now stands unconditionally; for the paid tier it was never in scope.** The question: whether a cross-source join is executed by the product at all. → `docs/spec/federation.md`.

(2) **⭐ If it holds, the vendor's thesis outruns its product by a wide margin.** Wren's blog names the *"Named shift"* from "Permanent Pipelines" to "Ephemeral Joins" and describes the agent that *"dynamically constructs a federated query, retrieves the data, joins it, answers the question, and then dissolves the connection."* A product bound to one data source per project cannot execute that sentence. The question: whether the ephemeral join in that sentence is executed by the product across every backend, delegated to a source, or handed to the caller — and, if executed, who authors each extraction, in which dialect, under what bound, and what happens when the bound is exceeded. → `docs/spec/federation.md`.

(3) **This is the correction the archive most needed.** The federation (no-lakehouse) argument reads Wren as an independent arrival at the same federation thesis, published earlier — this file is the evidence that qualifies it. The revised reading: **Wren arrived at the argument; the artifact is a separate question.** Convergence on a thesis is cheap and public; a shipped cross-dialect execution model with a measured refusal boundary is not. This does not make the convergence less real — it relocates where the scarcity is. → `docs/spec/federation.md`.

(4) **Connector breadth, said plainly.** Fifteen connectors are named on this page (sixteen in its repo source) and "22+ sources" are marketed. Breadth is a real advantage for a self-serve product and a smaller one for an operator-deployed product that meets each customer's stack individually — and one-source-per-project is exactly what makes that breadth cheap for Wren to maintain. The question: how many dialects a product's production history covers, and whether connector breadth or cross-source depth was bought — the two choices are consistent with each other, and neither is free. → `docs/spec/db_connection.md`.

(5) **Palantir sits in the same place.** [Foundry Virtual Tables](../palantir/260301_foundry_virtual_tables_architecture.md) records that cross-source pushdown does not exist for Palantir either, falling back to Spark reading both sides — the same shape, with Spark as the holding substrate. The *architecture* is the industry answer; the question is who has built it and on what substrate, not who invented it. → `docs/spec/federation.md`.
