# Position in the data stack — a data agent that copies rows before it can answer

## Overview
- **Vendor**: Microsoft (Microsoft Research, surfaced via Azure AI Foundry Labs)
- **Product**: Data Formulator (0.7 stable / 0.8.0b1 beta)
- **Subsystem**: stack positioning, data ingestion
- **Doc URL**: https://github.com/microsoft/data-formulator — README, the product's own documentation for an MIT-licensed OSS product
- **Source verified against**: the repo at `~/src/ref/data-formulator` @ `5477f0e2` (2026-08-15), because the vendor's own release post discloses no architecture
- **Captured at**: 2026-08-24
- **Topics**: data agent, governed connectors, parquet materialization, workspace copy, SPJ-only pushdown, Python/pandas transform, Data Thread, chart authoring, migration pole
- **Source language**: the `dev-guides/` set is written in **Chinese** (14 of 15 files; only `15-dataframe-serialization.md` is English). Every quotation below is **an English translation made at capture** of the Chinese original — not the vendor's wording, and not checkable without opening the source.

## Summary

Data Formulator is Microsoft Research's **data agent** — an agent that connects to enterprise sources, transforms data, and answers questions with charts and reports. The README states the problem it exists to solve in its own words:

> **"Data lives everywhere.** Connecting agents to files, databases, warehouses, and BI tools takes time. It is even harder when agents start answering before the relationships between data sources are clear."

Its answer is a **common connector layer plus a local workspace**, and that is the competitively decisive choice: the connector governs *the connection*, not the data's location. Every source table is copied into local parquet before any question is answered.

Three facts from the source, none of which appear in the vendor's own release material:

| | Mechanism | Where |
|---|---|---|
| **Ingestion** | *"Fetch data from external source and store as **parquet in workspace**"*, via *"External Source → Arrow → Parquet"* | `data_loader/external_data_loader.py` `ingest_to_workspace()` |
| **What may be sent to a source** | *"**Only source_table is supported (no raw query strings)** to avoid security and dialect diversity issues across loaders"* — a table name plus structured options only. The load-plan prompt names the shape: *"Selection, **Projection-free, Join-free** — SPJ without projection."* | `fetch_data_as_arrow()`; `agents/agent_simple.py` |
| **The ceiling** | `MAX_IMPORT_ROWS = 2_000_000`, applied as `size = min(opts.get("size", MAX_IMPORT_ROWS), MAX_IMPORT_ROWS)` then `LIMIT {size}`. The vendor's own guide calls it *"a backend hard ceiling, **to prevent abnormal requests**"* — an OOM backstop, not an analytic boundary | `external_data_loader.py:11`, per-loader `fetch_data_as_arrow()`; [`dev-guides/13-unified-row-limits.md`](https://github.com/microsoft/data-formulator/blob/main/docs/dev-guides/13-unified-row-limits.md) |

The transform itself runs on those local files: the committing action `visualize` takes *"Python code producing a DataFrame"* (`analyst/skills/core/tools.json`), and the agent skill instructs *"**Prefer plain pandas** for most tasks… Only use DuckDB when the dataset is very large"* (`analyst/skills/core/SKILL.md`) — where DuckDB attaches to the same local parquet via `create_duckdb_conn_with_parquet_views()`. Execution is one warm subprocess (`sandbox/local_sandbox.py`); there is no distributed tier.

## Snapshot context

Captured to fill a hole in the vendor set: **the migration pole had no representative.** Palantir is filed as *adjacent*, Snowflake and Databricks as *same product class* — all three require data to reach their platform, but the coverage table reads them on the semantic-layer axis, not on the movement axis. Data Formulator is the axis in its purest form, and it is fully open, so the claim is checkable rather than inferred.

It is also the direct counterpart to [Wren AI — Position in the data stack](../wrenai/260819_stack_position.md), which is emphatic in the other direction: **"Wren AI does not store rows. Your warehouse keeps storing rows. Wren AI sends planned SQL there for execution."** The two products answer the same question — *where does computation happen relative to the data* — and answer it oppositely, in the vendors' own words plus their own code.

⚠️ **Scope: this is Microsoft Research, not Microsoft's platform.** Data Formulator ships through Azure AI Foundry Labs, *"experimental technologies from Microsoft Research."* **Fabric and Power BI Copilot — Microsoft's actual competing product surface — are not captured**, and nothing here is evidence about them. Do not generalize from this open surface to the vendor.

## Key Insights

### What it claims to be

| | Claim |
|---|---|
| Layer | one visual workspace for exploring and analyzing data |
| Bar | *"with **no SQL or programming expertise required**"* — the user never sees SQL |
| Connects | files, local folders, databases, warehouses, BI tools (Databricks named in 0.8b1) |
| Stores | **rows, locally** — parquet in a workspace, capped at 2M |
| Reproducibility | *"creating **verifiable, reproducible code for every result**"*, run *"in an isolated environment"* |

### The ceiling is unpoliced

`fetch_data_as_arrow()` never compares the cap against the table's real size. It appends `LIMIT 2000000`, logs `Fetched {n} rows`, and returns. There is no overflow predicate, no exception, no warning to the user, and no signal to the agent. The `truncated` flags that exist in the codebase belong to **catalog tree listing** (`{"tree": [], "truncated": False}`), not to data loading.

So on a table larger than the cap, the first two million rows are seated in the workspace *as if they were the table*, and every aggregate computed on them is silently partial: a silently truncated result is a quiet wrong answer the caller mistakes for the whole. The other side's overflow contract is at `docs/spec/federation.md`.

The vendor's guide documents this as normal operation rather than as a hazard — *"even if the frontend passes a size above 2 million, the backend will **truncate**"* — and the surrounding design has three details worth recording:

- **The user holds a dial below the ceiling**, not the ceiling itself: `frontendRowLimit` in the Settings dialog, range `[100, 2_000_000]`, *"the **only** setting by which a user controls row count"*. So the operative limit is a number a user picked, applied as a blind `LIMIT` with no relation to the table's real size.
- **The demo/anonymous deployment is 100× tighter.** Ephemeral mode (`WORKSPACE_BACKEND = 'ephemeral'`, browser IndexedDB, no server state) defaults to `DEFAULT_ROW_LIMIT_EPHEMERAL = 20_000`.
- **File upload bypasses the limit entirely** — *"file upload is not subject to the `frontendRowLimit`"*, the whole file goes to workspace parquet. The cap governs the governed-connector path only, which is the opposite of where a guardrail would sit if the concern were correctness rather than request abuse.

### Freshness is a manual re-import

`datalake/catalog_refresh.py` refreshes the **catalog** — schema and table listings — on a TTL. The data side carries only `TableMetadata.last_synced`, a timestamp. Bringing a table up to date means importing it again, and since the agent cannot send an analytic query to the source, there is no path that reads live rows.

## Competitive read

Vendor positions, each with the section that holds the other side. Nothing about that side is stated here; it is read at the anchor.

**(1) Movement — the axis itself.** No raw query string reaches a source: the agent names a table, the load plan is *"Selection, Projection-free, Join-free — SPJ without projection"*, and what returns is **rows**, which meet a fixed ceiling. Aggregation and joins happen afterwards, on the local copy. The question this decides: where computation happens relative to the data — whether the agent authors the statement the source engine runs, so that what returns is **the answer**, or names a table and receives rows. The two are not two settings of one dial: one caps a bulk copy, the other sizes a query. → `docs/spec/federation.md`, `docs/spec/db_connection.md`.

**(2) The overflow contract is the sharper half.** The ceiling is unpoliced — no overflow predicate, no warning, no signal to the agent — and there is no rewritable artifact behind it: the agent never wrote the extraction, so there is nothing for it to narrow when the cap bites. **The absence of push-down and the absence of a self-correction loop are the same absence.** The question: what a row budget returns when it is exceeded — silence, an explicit refusal, or a signal that names which extraction overran and by how much, so the agent can rewrite it and push more work down. → `docs/spec/federation.md`.

**(3) Two design ideas that stand regardless of the architecture disagreement.**
- **Per-query cost and carbon surfaced in the UI** — duration, model, mode, nodes retrieved, tokens, LLM calls, estimated cost, estimated CO₂, with a measured 4.7× spread ($0.030–$0.140) uncorrelated with answer quality. Note the limit: Data Formulator *displays* these and never *acts* on them — observability, not control — though display is the precondition for any cost-aware routing. The question: whether per-turn cost is surfaced to an operator at all, and whether anything routes on it. → `docs/spec/agent_ops.md`.
- **State injection over re-derivation** — not from this page but from the same product family; see the research entry below.

**(3b) The release post's own thesis sentence is the sharpest thing Microsoft wrote here, and it is a claim about every chat-shaped surface.** From the 0.7 announcement: *"These workflows are difficult to reproduce inside **isolated chat interactions that lack persistent access to enterprise data, workflow history, and visualization context**."* It names three things a chat surface must carry — persistent data access, workflow history, visualization context — and is worth keeping as the clearest external statement of what the chat form factor costs. The question: which of the three a chat-shaped analytics surface carries across turns, and in what form. → `docs/spec/conversation.md`, `docs/spec/db_connection.md`. Note also the positioning contract it exposes: Data Formulator's bar is *"no SQL or programming expertise required"* — the user never sees SQL. A second question: whether the SQL is shown to the person who must stand behind the answer, and who is accountable for it. → `docs/spec/query_breakdown.md`, `docs/spec/nl2sql_runtime.md`.

**(4) DEFER — chart authoring and the canvas.** _DEFER — the subject is chart encoding and the canvas, which no product-architecture section covers. The `visualize` action's Python-DataFrame contract — arbitrary sandboxed code made verifiable afterwards — is a contrast anchor for `docs/spec/nl2sql_runtime.md`, and nothing else in the chart layer maps._

**(5) 🔴 This capture corrected the archive, then replaced the entry it corrected.** The research entry for the 0.7 announcement (`nl2sql/260528_…`, removed 2026-08-24) had filed the product as *"exactly the productization"* of [AI Can't Run on Untrusted Data: Why Agentic Analytics Requires Live Semantic Connectivity (260311)](../../ontology/260311_blog_agentic_analytics_requires_live_semantic_connectivity.md), which argued for attaching live to a governed semantic layer **rather than extracting and snapshotting**. The code shows extract-and-snapshot, so the product belongs on that line as a **counter-example**. This is the failure mode the directory exists to catch: the release post shares the vocabulary ("governed connectors") while the implementation takes the opposite side, and no amount of reading the post would have shown it. The entry was removed once this snapshot existed — a release announcement with no architecture, benchmark or number of its own is raw material for a capture, not an archive entry — and this document is now the sole record of both the vendor's claim and its contradiction.
