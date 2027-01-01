# Funnel Streaming Pipelines — Low-Latency Object Indexing

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: object-indexing
- **Doc URL**: https://www.palantir.com/docs/foundry/object-indexing/funnel-streaming-pipelines
- **Captured at**: 2026-03-01
- **Topics**: streaming indexing, low-latency, exactly-once, at-least-once, PK partitioning, real-time ontology sync


## Summary
Foundry's Funnel Streaming Pipeline is a low-latency ontology indexing path that bypasses the batch infrastructure and uses a Foundry stream as its input data source. It delivers seconds-to-minutes indexing latency, and the upstream Pipeline Builder must guarantee Primary Key-based partitioning and event timestamp ordering. Two consistency modes are supported — exactly-once (default, higher latency) and at-least-once (lower latency, with rare duplicates) — selectable according to the real-time requirements of the operational workflow. However, several constraints exist: a 1MB record-size limit, a maximum of 250 properties per object type, no support for user edits, and no support for multi-datasource objects (MDO).

## Snapshot context
Whereas [「Funnel Batch Pipelines」](260301_foundry_funnel_batch_pipelines.md) covered the 4-stage indexing architecture of the batch path, this document describes the streaming indexing path that bypasses batch to update ontology objects at seconds-to-minutes latency — PK partitioning and the exactly-once/at-least-once consistency modes.

## Key Insights

### Streaming indexing mechanism
Each record in the stream is processed in a changelog fashion, applying a "most recent update wins" strategy. The upstream must guarantee Primary Key-based partitioning and event timestamp ordering; out-of-order events break the integrity of the ontology data. Because stream records are indexed sequentially, the ordering guarantee of the input stream is the key precondition that determines the correctness of OSv2 updates.

### Consistency modes
- **Exactly-once (default)**: Incurs additional latency, but the Foundry application receives each object-set update exactly once. Suitable for scenarios where object-set automations must not be triggered more than once.
- **At-least-once**: Reduces latency, but in rare cases duplicate updates may occur. For example, an object-set automation may run multiple times for the same event, so choose this for workflows where idempotency is guaranteed.

### Constraints
- **Record size**: maximum 1MB per single record
- **Property count**: maximum 250 properties per object type
- **User edits**: not supported for streaming objects. Workarounds include pushing edits into the data stream, or using a separate non-streaming auxiliary object type
- **Multi-datasource (MDO)**: MDO configuration not supported
- **Monitoring**: no pipeline latency metric provided. Live data refresh is not supported in most Foundry applications outside of Workshop

### Batch vs Streaming comparison
Batch indexing is suited to large-scale historical backfills or processing events without ordering guarantees, while streaming indexing is suited to operational workflows that require sub-second latency. Streaming can adjust resources according to throughput via the Stream Compute Profile, allocating more resources to high-throughput streams and fewer to low-throughput streams to optimize compute cost. That said, streaming has limits on record size and property count, so batch may be more appropriate for complex object types.

## Architecture / Approach

```
External Sources                    Foundry Platform                    Ontology
┌──────────────┐
│ Kafka        │
│ Kinesis      │──→  Foundry Stream  ──→  Funnel Streaming  ──→  OSv2
│ Pub/Sub      │     (PK-partitioned,     Pipeline              (seconds)
│ Custom       │      timestamp-ordered)
└──────────────┘
                     ┌─────────────────────────────────────┐
                     │  Stream Compute Profile              │
                     │  (resource tuning: throughput-based) │
                     └─────────────────────────────────────┘
                     ┌─────────────────────────────────────┐
                     │  Consistency Mode                    │
                     │  - Exactly-once (default, +latency)  │
                     │  - At-least-once (lower latency)     │
                     └─────────────────────────────────────┘
```

## Practical Takeaways
- Streaming indexing is suited to operational workflows requiring sub-second latency (e.g., real-time inventory tracking, anomaly-detection alerts), while batch is cost-effective when minute/hour-level delay is acceptable.
- PK partitioning and timestamp ordering are mandatory preconditions, so they must be explicitly configured in the upstream Pipeline Builder.
- Exactly-once is the default, but if the workflow is idempotent you can switch to at-least-once to reduce latency.
- Objects that require user edits should be excluded from streaming, and an architecture pattern that pushes edits back into the stream should be considered.
- Tune the Stream Compute Profile to match throughput to prevent unnecessary resource consumption, and allocate sufficient resources in high-throughput scenarios so that pipeline lag does not occur.

## Related Posts
- [Ontology Architecture — Object Backend Overview](260301_foundry_object_backend_architecture.md)
- [Ontology Query Compute Usage](260301_foundry_ontology_query_compute_usage.md)


## Competitive read

The subject is streaming ingest, so this is a narrow read on one design *discipline* rather than on the mechanism.

(1) **Consistency is exposed as a caller's choice with a stated price.** Foundry does not decide exactly-once vs. at-least-once for the customer; it names both, states what each costs (latency vs. rare duplicate automation firings), and makes the workflow's idempotence the deciding question — "which guarantee do you want" is a contract surface rather than an internal default. The question: whether the strength of an execution guarantee is a named contract the deployment chooses, with its cost stated, or a default decided inside the product. → `docs/spec/nl2sql_runtime.md`.

(2) **The constraint list is the honest part, and it is the habit worth copying.** No user edits on streaming objects, no multi-datasource objects, 250 properties, 1 MB records, and — stated outright — **no pipeline latency metric**. Publishing what a fast path *cannot* do, including the missing observability, is a documentation posture. The question: whether a product's own architecture record states its unmet premises and its refusals beside its capabilities. → `docs/spec/query_guard_and_predict_timeout.md`, `docs/spec/federation.md`.

(3) **_DEFER — the subject is continuous stream ingest with a PK-partitioning and event-ordering precondition, which no product spec (`docs/spec/`) covers._** How an external source reaches the product is at `docs/spec/document.md`. `Q?: does any origin reach the product by push rather than by pull, and if so what ordering precondition does it carry?`
