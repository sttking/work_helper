# The loader contract — a source may be named, never queried

## Overview
- **Vendor**: Microsoft (Microsoft Research, via Azure AI Foundry Labs)
- **Product**: Data Formulator
- **Subsystem**: data connectors, loader development contract
- **Doc URL**: https://github.com/microsoft/data-formulator/blob/main/docs/dev-guides/3-data-loader-development.md (with [5-data-connector-api](https://github.com/microsoft/data-formulator/blob/main/docs/dev-guides/5-data-connector-api.md))
- **Source verified against**: `~/src/ref/data-formulator` @ `5477f0e2` (2026-08-15)
- **Captured at**: 2026-08-24
- **Topics**: loader interface, no-raw-SQL contract, dialect consistency, connector instances, credential vault, plugin loaders, catalog metadata
- **Source language**: the `dev-guides/` set is written in **Chinese** (14 of 15 files; only `15-dataframe-serialization.md` is English). Every quotation below is **an English translation made at capture** of the Chinese original — not the vendor's wording, and not checkable without opening the source.

## Summary

This is the contract every new data source must implement, and its central clause is a **prohibition stated in the vendor's own words, with the vendor's own reason**:

> *"`fetch_data_as_arrow` accepts only `source_table` (a table/collection/file/dataset identifier); it does **not accept raw SQL queries**, in order to ensure **security and dialect consistency**."*
> — `3-data-loader-development.md` §73

So the agent's reach into a source is bounded by an interface, not by policy: it may **name** a table and hand over structured options (projection, SPJ filters, sort, size), and a per-vendor loader assembles the statement. The developer checklist enforces the same boundary downward — *"a SQL-family loader must build filter conditions with parameterization, an identifier allow-list, or a controlled operator set; **concatenating an unvalidated operator/column is forbidden**"* (§320).

The surrounding layer is well-built and worth recording as the thing the prohibition buys:

| Concept | Shape |
|---|---|
| Loader type | registry key in `DATA_LOADERS` (`postgresql`, `mysql`, `superset`, …) |
| Connector instance | one live connection, `postgresql:analytics`; a user may hold `mysql:prod` and `mysql:staging` at once |
| Config merge | three layers — admin `connectors.yaml` → `DF_SOURCES__*` env → per-user `users/<identity>/connectors.yaml` |
| Credentials | encrypted per `identity + connector_id` in a vault, never in the connector JSON |
| Extension | a new source type is an `ExternalDataLoader` subclass, droppable via `DF_PLUGIN_DIR` without touching source — *"do not add a dedicated Flask route per data source"* |

## Snapshot context

Captured to hold the mechanism behind [Position in the data stack](260824_data_formulator_stack_position.md) at developer-contract resolution. The stack-position read established *that* nothing is pushed down; this establishes *that it is a designed invariant with a stated rationale*, not an unimplemented feature. That distinction decides whether the absence of push-down reads as a maturity gap or as an architectural position — it is the latter, stated by the vendor.

## Key Insights

### The prohibition is load-bearing, not incidental

Three properties follow from it and are visible in the interface:

- **Every loader is cheap to write and impossible to make expressive.** The required surface is `fetch_data_as_arrow`, `get_column_types`, `get_column_values`, `get_metadata`, `list_tables` — schema and enumeration. There is no seam through which an aggregate, a join, or a window function could reach a source, so no loader can offer one even if its backend does.
- **Filter construction is the framework's, not the agent's.** `build_where_clause_inline` / `build_source_filter_where_clause_inline` compile the structured conditions per dialect; the agent contributes values, never syntax.
- **The `probe` path is the one concession, and it is still SPJ.** Loaders implement `probe(path, query)` — *"Compile the SPJQ to PostgreSQL and run it server-side"* — a Selection-Projection-Join-Quantify shape the framework compiles. Server-side execution exists; agent-authored SQL does not.

### What the connector layer is *not*

`catalog_cache/<source_id>.json` mirrors the source's own table names, descriptions and column types so the agent's `search_data_tables` can find data with no live connection. It is a **cache of the source's metadata**, refreshed by re-calling `list_tables()`. Nobody authors it, nothing ranks it beyond text search, and it carries no assertion the source did not already make.

## Competitive read

Vendor positions, each with the section that holds the other side. Nothing about that side is stated here; it is read at the anchor.

**(1) Dialect diversity is named as the problem, and solved by never sending a query.** No dialect, no translation, no divergent-meaning bug — at the cost of pulling rows and losing every source-side operation. The prohibition is a designed invariant with a stated rationale, not a missing feature. The question this decides: how dialect diversity is handled — by refusing to speak any dialect, by a system-owned translator, or by the agent authoring each engine's dialect directly with the statement kept inspectable — and which failure each choice makes possible. → `docs/spec/federation.md`, `docs/spec/db_connection.md`.

**(2) The stated reason has two grounds — *security* and *dialect consistency* — and draws one inference from them: safety requires taking authorship away from the agent.** The question: whether safety is a deterministic check outside the model on an agent-authored statement, or the removal of authorship; and whether a translation that *succeeds with a different meaning* is a worse failure than a dialect the agent can be shown to have gotten wrong — a failure-type question, not a safety-vs-freedom trade. Watch this one: it is the same claim ThoughtSpot makes for the composer architecture ([thoughtspot/spotter_semantic_layer](../thoughtspot/260814_spotter_semantic_layer.md)), now with a second independent vendor behind it. → `docs/spec/nl2sql_runtime.md`, `docs/spec/access_shaping.md`.

**(3) The catalog cache is the null hypothesis for any curated layer.** Mirror the source catalog, search it as text, author nothing — and it is free. It is worth holding as the honest floor a curation investment (operator-authored descriptions, expressions, joins, merge as an explicit decision) must beat, and the comparison is cheap to run because the mirror costs nothing. The question: what a curated layer buys that a mirrored catalog does not. → `docs/spec/semantic_layer.md`, `docs/spec/agent_ops.md`. **One rule inside it stands on its own**: the workspace metadata keeps *source-system* descriptions strictly separate from *user-written* ones and forbids the former overwriting the latter (see [Workspace storage](260824_workspace_storage_architecture.md)). The question there: whether a machine-sourced label may ever overwrite a human-verified one. → `docs/spec/column_label_gate.md`.

**(4) DEFER — connector lifecycle, credential vault, plugin registry.** _DEFER — the subject is connector lifecycle: a user-facing catalog of connection instances, a credential vault, and a plugin surface for third-party sources. The three-layer admin/env/user config merge is a deployment pattern, not an agent-architecture claim. The nearest section by subject is `docs/spec/db_connection.md`._
