# Incremental Pipelines — Efficient Data Processing Overview

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: building-pipelines
- **Doc URL**: https://www.palantir.com/docs/foundry/building-pipelines/incremental-overview
- **Captured at**: 2026-03-01
- **Topics**: incremental pipeline, APPEND, SNAPSHOT, transaction types, efficient data processing, change-only processing


## Summary
Foundry's Incremental Pipeline is a pattern that, instead of reprocessing the entire dataset each time, processes only the data added, changed, or deleted since the last build, greatly reducing compute cost. The key is understanding the difference between the two transaction types, APPEND and SNAPSHOT: APPEND keeps the existing data and adds only new files, while SNAPSHOT replaces the entire previous dataset. Incremental builds are chained, so the output type of an upstream transform determines the processing scope of a downstream transform — if the upstream is APPEND, the downstream reads only new rows, and if the upstream is SNAPSHOT, the downstream must recompute everything. By maintaining incremental processing consistently through this structure across large-scale data pipelines, compute time and cost can be dramatically reduced.

## Snapshot context
Whereas [「Pipeline Trigger Types」](260301_foundry_pipeline_trigger_types.md) covered the trigger mechanisms (time/event/compound) that automatically launch a pipeline when source data changes, this document describes the incremental build model — the APPEND/SNAPSHOT transaction types and chaining semantics — by which a pipeline launched by such a trigger processes only the changes rather than reprocessing the entire dataset.

## Key Insights

### APPEND vs SNAPSHOT transaction model
- **APPEND transaction**: Adds only new files (data) to the dataset without modifying or deleting existing files. The downstream pipeline can identify and process only the files added since the last build, so there is no need to scan the entire dataset. Optimal for append-only patterns such as event logs, sensor data, and transaction records.
- **SNAPSHOT transaction**: Replaces the entire previous state of the dataset with a new state. From the downstream pipeline's perspective, the whole dataset is perceived as having changed, so the benefit of incremental processing disappears and a full recompute is required. Used when the entire state is meaningful, such as for dimension tables or reference data.

### Incremental build chaining
Incremental builds propagate along the pipeline chain. Each transform's behavior is determined by the transaction type of its input dataset:
- **Upstream APPEND → downstream APPEND**: The most efficient pattern. The downstream transform reads and processes only the rows newly added upstream and outputs them as APPEND. The entire chain retains the incremental benefit.
- **Upstream SNAPSHOT → downstream forced recompute**: When an upstream transform outputs a SNAPSHOT, the downstream transform treats the entire input as changed and must reprocess all data. This "cascading SNAPSHOT" effect propagates along the chain, nullifying the incremental benefit of every downstream pipeline.

### Maintaining incremental performance
To maintain the performance of incremental pipelines, watch out for the following:
- **Prevent cascading SNAPSHOTs**: If a SNAPSHOT transaction occurs in the middle of a pipeline chain, the incremental benefit of every stage after it disappears. Use APPEND transactions as the default as much as possible, and apply SNAPSHOT only in a limited way when strictly necessary.
- **Prevent an excess of small files**: If frequent APPEND builds are repeated, a large number of small files accumulates, increasing file-listing and I/O overhead in subsequent builds.
- **File Compaction**: To address the small-files problem, periodically perform file compaction to merge many small files into a few large ones. Compaction optimizes only the physical file structure without changing the data content.
- **Retention policy**: Clean up old transaction data to free up storage space and avoid unnecessary history scans during incremental builds.

## Architecture / Approach

```
                    APPEND          APPEND          APPEND
  ┌──────────┐    ┌──────────┐    ┌──────────┐    ┌──────────┐
  │  Source   │───→│Transform1│───→│Transform2│───→│ Ontology  │
  │ (Raw Data)│    │ (Filter) │    │ (Enrich) │    │ (Objects) │
  └──────────┘    └──────────┘    └──────────┘    └──────────┘
       │               │               │               │
   New rows only   New rows only   New rows only   New objects only
       │               │               │               │
  ─────┴───────────────┴───────────────┴───────────────┴──────→ Time

  ※ If the entire chain is APPEND, each stage processes only the
    new data since the previous build → minimizes compute cost

  ⚠ If a middle stage switches to SNAPSHOT:

                    APPEND         SNAPSHOT          FULL RECOMPUTE
  ┌──────────┐    ┌──────────┐    ┌──────────┐    ┌──────────┐
  │  Source   │───→│Transform1│───→│Transform2│───→│ Ontology  │
  └──────────┘    └──────────┘    │(full replace)│  │(must reprocess)│
                                  └──────────┘    └──────────┘
       │               │               │               │
   New rows only   New rows only   ALL data       ALL objects
                                  replaced        recomputed
```

## Practical Takeaways
- **Choose APPEND as the default transaction type**: Unless there is a special reason, set every transform's output to APPEND to maintain the incremental chain. Use SNAPSHOT only for dimension tables or reference data where a full-state replacement is strictly required.
- **Plan transaction types in advance when designing a pipeline chain**: If a SNAPSHOT is inserted in the middle of the chain, every downstream stage after it switches to a full recompute, so when designing the pipeline DAG you must analyze the propagation impact of transaction types beforehand.
- **Prevent small-file accumulation with periodic file compaction**: Set up a regular compaction schedule to prevent file fragmentation caused by frequent APPEND builds. This has a direct impact on read performance and downstream build efficiency.
- **Run monitoring and retention policies in parallel**: Set a retention policy so that transaction history does not accumulate indefinitely, and monitor build-time trends to detect early the point at which incremental performance degrades.
- **Propagate the incremental benefit to Ontology Object Sync**: When syncing to the Object Backend as well, if the upstream maintains APPEND, only new objects are indexed, greatly reducing the load on Object Storage.

## Related Posts
- [Ontology Architecture — Object Backend Overview](260301_foundry_object_backend_architecture.md)


## Competitive read

The ETL mechanics do not transfer, but the **cascading-SNAPSHOT** failure is a general shape that recurs on other surfaces, and the question it raises is the value here.

(1) **One upstream full-replace nullifies every downstream incremental benefit — and the fix is to make the dependency visible.** Foundry encodes it in the artifact itself: the transaction type (APPEND vs. SNAPSHOT) *is* the declaration, so a downstream stage can read what its input did and nobody has to remember the chain. The change is self-describing in the data, and the mechanism does not depend on anyone remembering to announce it. The question: when a derived artifact is built from many inputs, whether a change is self-describing in the input or is the producer's obligation to announce — and which of the two survives a new input being wired in. → `docs/spec/semantic_layer_retrieval.md`.

(2) **The small-files / compaction problem is the accumulated cost of *many* incremental writes to a materialized store.** Fragmentation accrues because the store persists across builds, and the 80% reindex threshold in [Funnel Batch Pipelines](260301_foundry_funnel_batch_pipelines.md) is the same accrual measured another way. The question: whether a derived artifact is an accumulating store that fragments, or a regenerable cache rebuilt whole and evictable at any time. → `docs/spec/document.md`, `docs/spec/semantic_layer_retrieval.md`.

(3) **_DEFER on the transaction model itself — the subject is dataset lineage and build scheduling, which no product spec (`docs/spec/`) covers._** APPEND/SNAPSHOT semantics presume Foundry owns the dataset lineage and the scheduler that runs the chain.
