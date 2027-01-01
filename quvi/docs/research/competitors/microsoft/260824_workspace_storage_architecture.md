# Workspace storage — where the copied rows live, and what stands in for a semantic layer

## Overview
- **Vendor**: Microsoft (Microsoft Research, via Azure AI Foundry Labs)
- **Product**: Data Formulator
- **Subsystem**: workspace storage, table metadata, catalog cache
- **Doc URL**: https://github.com/microsoft/data-formulator/blob/main/docs/dev-guides/9-workspace-storage-architecture.md
- **Source verified against**: `~/src/ref/data-formulator` @ `5477f0e2` (2026-08-15)
- **Captured at**: 2026-08-24
- **Topics**: per-user workspace, parquet store, workspace.yaml, catalog cache, source vs user descriptions, three storage backends, content hash
- **Source language**: the `dev-guides/` set is written in **Chinese** (14 of 15 files; only `15-dataframe-serialization.md` is English). Every quotation below is **an English translation made at capture** of the Chinese original — not the vendor's wording, and not checkable without opening the source.

## Summary

The disk layout for the copies. Under `DATA_FORMULATOR_HOME` (default `~/.data_formulator`), each identity gets a directory, and each workspace inside it holds four files plus a `data/` folder of parquet:

```
users/<identity_id>/
├── connectors/       <source_id>.json    — connection params, no secrets
├── catalog_cache/    <source_id>.json    — mirrored source catalog
└── workspaces/<workspace_id>/
    ├── workspace_meta.json   ~150 B, list-page index only
    ├── workspace.yaml        table metadata — schema, no rows
    ├── session_state.json    frontend Redux snapshot — **includes full rows**
    ├── .workspace.lock       flock / LockFileEx around workspace.yaml
    └── data/*.parquet        the copied tables
```

`workspace.yaml` is the backend's index: per table a `filename`, `content_hash` (refresh dedup), `row_count`, `source_type` (`upload | data_loader`), `loader_type`, `source_table`, and a column list of `{name, dtype, description}`. Explicitly **not** stored there: data rows, chart configs, UI state, and user-written metadata.

Three backends share the semantics: `local` and `azure_blob` persist server-side with the frontend holding only a sample, while `ephemeral` keeps everything in browser IndexedDB for demo/anonymous deployments.

## Snapshot context

The storage half of [Position in the data stack](260824_data_formulator_stack_position.md). That read established that rows are copied; this shows what the copy costs to keep and what metadata the product accumulates around it — which turns out to be the closest thing it has to a semantic layer, and it is a mirror rather than an authored artifact.

## Key Insights

### Rows are stored twice

`data/*.parquet` holds the table, and `session_state.json` holds *"the tables' full row data"* again, as part of the frontend state snapshot, which the guide sizes at *"a few hundred KB to a few MB"*. One is the compute substrate, the other is session restore.

Sensitive fields are stripped from that snapshot rather than encrypted — `models`, `selectedModelId`, `dataLoaderConnectParams`, `identity`, `agentRules`, `serverConfig` are not persisted.

### The catalog cache is what the agent searches

`catalog_cache/<source_id>.json` is a **best-effort mirror of the source's own catalog** — table names, descriptions, column names and types — written after a successful connect and overwritten on manual refresh. `search_data_tables` reads two layers, both read-only, neither touching the network: workspace tables first, then this cache. *"if the cache is missing or corrupt it is skipped; no remote connection and no live fetch is triggered."*

Its security boundary is stated: catalog-light information only, never `loader_params`, credentials, connection strings or internal paths.

### Two description fields, and a rule that source never overwrites user

| Field | Owner | Source | Writable | Written when |
|---|---|---|---|---|
| `TableMetadata.description` | backend `Workspace` | source system's table description | read-only | import / refresh |
| `ColumnInfo.description` | backend `Workspace` | source system's column comment | read-only | import / refresh |
| `DictTable.attachedMetadata` | frontend Redux | the user's own business note | user-editable | metadata dialog save |

The governing rules: *"the source-system description never overwrites `attachedMetadata`"* — and the two live in different files, so a refresh cannot reach the user's text. An empty-string `description` from a loader means the source cleared it; a **missing** key means keep what is there.

## Competitive read

Vendor positions, each with the section that holds the other side. Nothing about that side is stated here; it is read at the anchor.

**(1) Machine-sourced and human-written descriptions are different fields in different files, and refresh touches only the machine's.** It joins the Databricks and ThoughtSpot data points already recorded in this directory's log: **non-destructive refresh is becoming the settled position across vendors.** The question this decides: whether an automated or source-sourced label can ever silently overwrite a human-verified one, and which text a sync is forbidden to clobber. → `docs/spec/column_label_gate.md`, `docs/spec/semantic_layer.md`.

**(2) The metadata is a mirror, not a layer.** Everything the agent searches is what the source already said about itself. There is no authored expression, no join declaration, no exposure policy, no authority ranking — so nobody has to maintain any of it. That is the honest null hypothesis against any curation cost, and it is worth naming as such rather than dismissing. The question the pair poses: *what does a curated layer buy that a mirrored catalog does not*, and whether the answer is measurable at enterprise schema scale. → `docs/spec/semantic_layer.md`, `docs/spec/semantic_layer_retrieval.md`.

**(3) A per-table `content_hash` makes "has this source data actually changed" answerable without re-reading.** That is what lets refresh dedup, and it is a cheap mechanism for one corner of a catalog health signal. _Scope: it fingerprints copied data, so the transferable part is the idea of a per-asset change fingerprint, not this implementation — a table that was never copied has nothing to hash._ The question: whether a catalog carries any per-asset change signal at all, and what surfaces when the source has moved under it. → `docs/spec/semantic_layer.md`, `docs/spec/document.md`.

**(4) DEFER — the three storage backends and the lock file.** _DEFER — the subject is per-user workspace persistence and session restore of result rows, which no product-architecture section covers; the `local / azure_blob / ephemeral` split is a deployment concern for a single-user desktop-to-cloud product. The nearest section by name is `docs/spec/data_layer.md`._
