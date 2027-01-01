# Ontology Query Compute Usage

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: ontologies
- **Doc URL**: https://www.palantir.com/docs/foundry/ontologies/query-compute-usage
- **Captured at**: 2026-03-01
- **Topics**: Object Storage, compute-seconds, pruning, Spark handoff, V1 vs V2, query cost


## Summary
An official document explaining how compute is measured and attributed during Foundry Ontology queries. It covers in detail the differences in the query execution mechanism between V1 (Phonograph) and V2 (OSv2), and explains the key optimization strategy of pruning-based index traversal that evaluates 1,000x fewer records out of tens of billions. V2 has 4x lower fixed overhead than V1 (4 vs 16 compute-seconds) and adopts a hybrid architecture that automatically hands off to a Spark cluster for large-scale Search Around and writeback operations.

## Snapshot context
Whereas [「Foundry Object Backend Architecture」](260301_foundry_object_backend_architecture.md) covered the overall service structure of the ontology backend, this document quantitatively compares the specific compute-measurement model during query execution and the V1↔V2 performance differences.

## Key Insights

### The 4 query types
- **Filters**: reduce an Object Set (condition-based filtering)
- **Aggregations**: compute functions such as sum and average
- **Search Arounds**: cross-filter between Object Sets (Link-based)
- **Writebacks**: update property values

### V1 (Phonograph) vs V2 (OSv2) compute model

| Item | V1 (Phonograph) | V2 (OSv2) |
|------|------------------|-----------|
| query fixed overhead | **16 compute-seconds** | **4 compute-seconds** |
| optimization method | index traversal + pruning | index traversal + pruning (improved) |
| large-scale processing | processed within the index cluster | **automatic handoff to a Spark cluster** |
| Search Around threshold | - | Spark when over 100,000 objects |
| Writeback threshold | - | Spark when over 10,000 objects |

### Pruning mechanism
- Strategically traverses the distributed index to avoid processing unnecessary data
- Counts each evaluated record as one "hit"
- **Actually evaluates 1,000x fewer records** out of tens of billions of records — the key performance optimization

### Compute overhead details

| Operation type | Minimum Compute-Seconds |
|-----------|---------------------|
| V1 query | 16 |
| V2 query | 4 |
| Object Actions | 18 |
| Functions on Objects | 4 |

- Actions scaling: an initial 18 seconds + 1 additional second per object after the first object

### Spark handoff (V2 only)
- When a Search Around exceeds 100,000 objects or a writeback exceeds 10,000 objects, OSv2 **activates a Spark cluster** on demand
- A hybrid of index-based processing and Spark processing — index for small scale, Spark for large scale

### Compute attribution patterns
- Query compute is attributed to the originating resource, such as a Workshop app, Quiver dashboard, or Vertex application
- Without a resource context, it is attributed to the queried Object Type (split evenly across multiple types)
- When using Object Explorer or the Object APIs (OSDK), it is attributed directly to the Object Type

## Practical Takeaways
- V2 has 4x lower fixed overhead than V1 (4 vs 16), making it cost-effective for frequent small queries
- Large Search Arounds (100K+) and writebacks (10K+) are processed via Spark handoff, so query design that accounts for these thresholds is important
- Pruning efficiency is the crux of cost — the index design and filter conditions determine the number of "hits"
- Leveraging resource-based attribution such as Workshop/Quiver enables tracking compute cost per team/project

## Related Posts
- 「AIP Virtual Tables」


## Competitive read

A vendor that owns the engine, stating cost thresholds in object counts — read against the question of what a "will this query be too expensive" gate can measure.

(1) **Palantir declares thresholds because it owns the engine.** Search Around above 100,000 objects hands off to Spark, writeback above 10,000 does the same, and a query carries a known fixed overhead (4 compute-seconds on V2, 16 on V1). Those are *object-count* thresholds on an index Foundry built and instruments — the concrete picture of what a volume/cardinality axis looks like when it *can* be collected. The question: what a safety gate that holds only a SQL string against someone else's database can measure — whether it can tell `WHERE id=7` from `WHERE id=42`, or must judge by similarity to a pool of statements measured safe. → `docs/spec/query_guard_and_predict_timeout.md`.

(2) **Pruning is a property of owning the index.** "Evaluates 1,000× fewer records out of tens of billions" is available because the index, the traversal and the hit counter are all Foundry's. The question: whether any of this transfers to a product that owns none of the three — and whether its absence there is a gap or a structural consequence. → `docs/spec/query_guard_and_predict_timeout.md`, `docs/spec/data_layer.md`.

(3) **Compute attribution: Foundry attributes query compute to the originating resource (a Workshop app, a dashboard), falling back to the Object Type.** `Q?: should a run carry an attributable cost unit back to the asking surface (chat session / report / MCP client), so per-team or per-tenant query cost is answerable, as distinct from the identifiers a run carries for tracing?` → `docs/spec/conversation.md`, `docs/spec/service_seam.md`.
