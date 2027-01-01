# Funnel Batch Pipelines — Object Indexing Architecture

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: object-indexing
- **Doc URL**: https://www.palantir.com/docs/foundry/object-indexing/funnel-batch-pipelines
- **Captured at**: 2026-03-01
- **Topics**: Object Data Funnel, batch indexing, changelog generation, merge changes, hydration, incremental indexing, live pipeline


## Summary
Foundry's Object Data Funnel reflects datasource changes into Object Storage v2 (OSv2) search nodes through a 4-stage batch indexing pipeline (Changelog Generation, Merge Changes, Indexing, Hydration). In the Changelog Generation stage it computes the datasource diff and generates an intermediate changelog dataset in APPEND form, and in the Merge Changes stage it joins user edits (Actions) by primary key. It performs incremental indexing by default, and automatically switches to a full reindex when more than 80% of all rows have changed. The Live Pipeline runs whenever the datasource is updated, and when user edits occur it runs every 6 hours even without a datasource update to durably persist the edited content.

## Snapshot context
Where [「Pipeline Trigger Types」](260301_foundry_pipeline_trigger_types.md)→[「Incremental Pipelines」](260301_foundry_incremental_pipelines_overview.md)→[「Incremental Transforms」](260301_foundry_incremental_transforms_code_patterns.md) covered the pipeline chain from source-change detection to incremental data processing, this document explains the final stage in which that processed data is converted into ontology objects — the Object Data Funnel's 4-stage batch indexing (Changelog→Merge→Index→Hydration).

## Key Insights

### The 4-stage batch indexing pipeline
1. **Changelog Generation** - The Funnel automatically computes the data difference (diff) of every datasource. An intermediate changelog dataset is generated and recorded as an APPEND transaction. It identifies additions/modifications/deletions between the previous snapshot and the current snapshot.
2. **Merge Changes** - It joins all changelog datasets and recent user edits (modifications via Actions) by the object type's primary key (PK). The merged result is stored in a separate dataset, and when there are multiple changes for the same PK, a "most recent transaction wins" strategy is applied.
3. **Indexing** - It converts the merged rows into a format compatible with the configured object database (e.g., OSv2). For OSv2, they are converted into index files and stored in the index dataset. The conversion is done into the format appropriate for each DB type.
4. **Hydration** - The object database prepares the indexed data into a queryable state. For OSv2, this is the process of downloading the index files to the search nodes' disks. Once this stage completes, the data can respond to real-time queries.

### Incremental vs full reindex
- **Incremental indexing**: This is the default behavior. It reindexes only changed rows, saving processing time and resources. OSv2 synchronizes the object type with a "most recent transaction wins" strategy.
- **Full reindex trigger conditions**:
  - More than 80% of all rows have been modified (default threshold)
  - A schema change to the object type requires a replacement pipeline
  - A user manually triggers a reindex in the Ontology Manager

### Live Pipeline vs Replacement Pipeline
- **Live Pipeline**: Runs whenever the datasource is updated. When user edits (Actions) occur, it runs automatically every 6 hours even without an explicit datasource update, durably persisting the edit data to Foundry. This 6-hour cycle is a built-in control mechanism for reliably preserving user edits.
- **Replacement Pipeline**: Provisioned when an object type's schema changes. It reindexes the entire data to fit the new schema in the background while the existing live pipeline keeps serving. Upon the first successful completion it replaces the existing live pipeline.

### Merging user edits
- User edits (modifications via Actions) are immediately reflected in the object database's index. This lets users see the changes right after editing.
- In the Merge Changes stage, when a datasource change and a user edit conflict on the same primary key, it is resolved with the "most recent transaction wins" strategy. The value of the most recent transaction becomes the final result.
- The 6-hour batch run serves to durably store the immediately-applied edits into Foundry datasets. This is the mechanism that guarantees the durability of edit data that previously existed only in the index.

## Architecture / Approach

```
┌─────────────┐
│ Datasource  │  (backing dataset update)
│ (Raw Data)  │
└──────┬──────┘
       │
       ▼
┌──────────────────┐
│ 1. Changelog Gen │  compute data diff → APPEND changelog dataset
│   (Data Diff)    │
└──────┬───────────┘
       │
       ▼
┌──────────────────┐    ┌─────────────────┐
│ 2. Merge Changes │◄───│  User Edits     │
│   (Join by PK)   │    │  (via Actions)  │
└──────┬───────────┘    └─────────────────┘
       │  "most recent transaction wins"
       ▼
┌──────────────────┐
│ 3. Indexing      │  row → index file (format per DB type)
│   (Row → Index)  │
└──────┬───────────┘
       │
       ▼
┌──────────────────┐
│ 4. Hydration     │  index file → download to search-node disk
│   (→ OSv2 Nodes) │
└──────┬───────────┘
       │
       ▼
┌─────────────────────────────────┐
│ OSv2 Search Nodes               │
│ (ready to serve real-time queries) │
└─────────────────────────────────┘

[Pipeline types]
  Live Pipeline:        on datasource update + every 6 hours when edits occur
  Replacement Pipeline: runs in background on schema change → replaces Live after completion
```

## Practical Takeaways
- **Incremental indexing is the default**: in most cases only changed rows are reprocessed, enabling efficient indexing even on large datasets. Be aware of the 80% threshold and consider that a full reindex may occur during bulk-change operations.
- **Dual-reflection structure of user edits**: edits are immediately reflected in the index but are also durably stored in Foundry datasets via the 6-hour batch. This dual structure guarantees both immediacy and durability.
- **Zero-downtime transition on schema change**: while the replacement pipeline reindexes with the new schema in the background, the existing live pipeline keeps serving, so query availability is maintained even during schema migration.
- **PK-based conflict resolution**: conflicts between datasource changes and user edits are resolved automatically by the "most recent transaction wins" strategy, so no separate conflict-resolution logic is needed.
- **Scalability of the Funnel architecture**: each of the 4 pipeline stages generates an independent dataset, so each stage can be monitored and debugged individually.

## Related Posts
- [Ontology Architecture — Object Backend Overview](260301_foundry_object_backend_architecture.md)
- [Ontology Query Compute Usage](260301_foundry_ontology_query_compute_usage.md)


## Competitive read

Most of this document is ETL machinery. The one mechanism with another side is **user-edit durability** — how an edit made through the product's own surface becomes durable, and what window exists in between.

(1) **Dual-reflection: a user edit is applied to the index at once so the user sees it, then a batch every six hours persists it durably into datasets** — immediacy and durability bought with a **scheduled window in which the only copy lives in an index**. The stated reason is scale: edits ride a distributed index that cannot be rewritten per click. The question: whether an edit surface has an observable stale window between "the editor sees it" and "it is durable", and whether the mutation log is recovery material or audit only.

(2) **"Most recent transaction wins" on PK conflict** — a policy that exists because a background pipeline competes with the human editor for the same row. Useful as the contrast that shows what a background ingest path *adds* to an edit surface. The question: whether any ingest path competes with a human edit for the same row at all, and so whether a conflict policy has to be stated.

(3) **The 80% full-reindex threshold is the cost of a materialized index** — a partial-vs-full decision that has to be tuned whenever the index is the artifact that must stay correct. Same observation as [Object Backend Overview](260301_foundry_object_backend_architecture.md), seen from the maintenance side. The question: whether the queryable artifact is canonical (and so maintained by threshold) or a regenerable derivation of something else that is. → `docs/spec/document.md`.

(4) **_DEFER on the four-stage pipeline itself (Changelog → Merge → Index → Hydration) — the subject is a customer-data ETL pipeline (read-to-INSERT-rows), which no product spec (`docs/spec/`) covers._**
