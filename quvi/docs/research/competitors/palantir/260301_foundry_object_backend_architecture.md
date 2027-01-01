# Ontology Architecture — Object Backend Overview

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: object-backend
- **Doc URL**: https://www.palantir.com/docs/foundry/object-backend/overview
- **Captured at**: 2026-03-01
- **Topics**: Object Storage, Phonograph, OSv2, Object Data Funnel, ontology indexing, distributed index


## Summary
An official document describing the overall architecture of the Foundry Ontology backend. The ontology functions as an operational layer (a digital twin) that maps datasets and models to real-world entities, and it carries three responsibilities: data-source management, query/aggregation, and write orchestration. Its core services are OMS (metadata), Object Storage (the index DB), OSS (reads), Actions (writes), Object Data Funnel (ingestion orchestration), and Functions on Objects (code logic). Object Storage is evolving from V1 (Phonograph) to V2 (OSv2), where V2 separates the indexing and query subsystems and supports tens of billions of records per object type.

## Snapshot context
Whereas 「AIP Virtual Tables」 covered the zero-copy connection to external data platforms, this document describes how that connected data is indexed and queried inside the ontology — the internal mechanism of the Object Data Funnel → Object Storage → OSS pipeline.

## Key Insights

### The 6 core ontology backend services
- **Ontology Metadata Service (OMS)**: schema definitions for ontology entities such as Object Types, Link Types, and Action Types
- **Object Storage (Object DB)**: indexed data storage, query processing, and user-edit orchestration
- **Object Set Service (OSS)**: read-only — search, filtering, aggregation, and object loading
- **Actions Service**: applies structured user edits to the Object DB
- **Object Data Funnel**: reads data from data sources (Foundry datasets, Virtual Tables) and user edits, and transforms/loads it into the Object DB as an index
- **Functions on Objects**: executes code logic in an operational context

### Object Storage V1 (Phonograph) → V2 (OSv2) evolution
| Item | V1 (Phonograph) | V2 (OSv2) |
|------|------------------|-----------|
| architecture | unified indexing·storage·query·edit-tracking | subsystems separated (indexing ↔ query) |
| scale | billions of records | **tens of billions of records** per object type |
| indexing | batch | **incremental indexing** (enabled by default) |
| multi-source | not supported | multi-datasource object types + fine-grained permissions |
| edits | limited | up to **10,000 objects** edited in a single action |
| streaming | not supported | streaming data sources supported |
| property limit | - | up to **2,000 properties** per object type |
| Search Around | - | default **100,000 objects** limit |
| end of support | unavailable after 2026-06-30 | current standard |

> ⚠️ **Snapshot expiry (noted 2026-08-14).** This document was captured `2026-03-01`, when the V1→V2 migration was still open. **That deadline has passed** — V1 (Phonograph) is gone, so the V1 column below is history, not a live choice, and any V1 figure here (16 compute-seconds, batch-only indexing, billions-not-tens-of-billions) describes a system that no longer exists. Re-fetch the Doc URL before citing V1/V2 as a comparison.

### The role of the Object Data Funnel
- Reads data from Foundry datasets or Virtual Tables and transforms/loads it into the ontology index
- Critical in cross-source scenarios: **materializes data from different sources into an index in advance**
- Cross-source joins at the ontology level are based on a pre-loaded index, not a real-time federated query

### The ontology as a digital twin
- Semantic element: the mapping between datasets and real-world entities
- Kinetic element: executable actions that affect the real world

## Architecture / Approach

```
┌─────────────────────────────────────────────────────────┐
│                    Ontology Layer                        │
│  ┌─────────────────────────────────────────────────┐    │
│  │          Ontology Metadata Service (OMS)         │    │
│  │   Object Types │ Link Types │ Action Types       │    │
│  └─────────────────────────────────────────────────┘    │
│                                                          │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  │
│  │  Object Set   │  │   Actions    │  │  Functions   │  │
│  │  Service(OSS) │  │   Service    │  │  on Objects  │  │
│  │  (read/query) │  │ (write/edit) │  │ (code logic) │  │
│  └──────┬───────┘  └──────┬───────┘  └──────────────┘  │
│         │                  │                             │
│  ┌──────▼──────────────────▼───────┐                    │
│  │     Object Storage (V2/OSv2)     │                    │
│  │  indexing ↔ query subsystems     │                    │
│  │  (tens of billions, incremental) │                    │
│  └──────────────▲──────────────────┘                    │
│                 │                                        │
│  ┌──────────────┴──────────────────┐                    │
│  │      Object Data Funnel          │                    │
│  │  data sources → index xform/load │                    │
│  └──────┬──────────────┬───────────┘                    │
│         │              │                                 │
└─────────┼──────────────┼─────────────────────────────────┘
          │              │
   ┌──────▼─────┐ ┌─────▼──────────┐
   │  Foundry    │ │ Virtual Tables  │
   │  Datasets   │ │ (BigQuery,      │
   │  (Parquet)  │ │  Snowflake...) │
   └─────────────┘ └────────────────┘
```

## Practical Takeaways
- The ontology's cross-source join is **pre-materialization + index-based pruning**, not a real-time federated query — the Object Data Funnel loads data into the index in advance
- V1 (Phonograph) is unavailable after 2026-06-30 — migration to V2 (OSv2) is mandatory
- OSv2's subsystem separation (indexing ↔ query) enables independent scaling in large-scale environments
- OSv2 constraints such as 2,000 properties per object type and the 100,000-object Search Around limit must be considered at design time

## Related Posts
- [Foundry Virtual Tables Architecture](260301_foundry_virtual_tables_architecture.md)
- [Foundry Ontology Query Compute Usage](260301_foundry_ontology_query_compute_usage.md)
- [Ontology: Finding Meaning in Data](../../ontology/230414_Ontology_Finding_Meaning_In_Data.md)
- [Connecting AI to Decisions with the Palantir Ontology](../../ontology/251124_Connecting_AI_To_Decisions_With_Ontology.md)


## Competitive read

The single most useful competitive datapoint in this corpus, because it prices one side of the cross-source-join choice. Nothing about the other side is stated here; it is read at the anchor.

(1) **Cross-source join is pre-materialized continuously.** The Object Data Funnel loads every source into the index **in advance**, so an ontology-level cross-source join is index-based pruning, never a live federated query. Foundry buys constant-time joins with a standing indexing pipeline plus its whole operational surface (this doc's other half) — the primitive is *bring both sides to one engine*, and the cost is paid permanently rather than per query. The question this decides: at what moment the two sides of a cross-source join are brought to one engine — in advance, or at query time — and who carries the standing cost. → `docs/spec/federation.md`.

(2) **OSv2's numbers are the price tag on that choice, and they bound the comparison honestly.** Tens of billions of records per object type, 2,000 properties, a 100,000-object Search Around ceiling, and a hard V1→V2 migration deadline. Any argument to "just index everything" has to accept this apparatus; where a limit is reached, Foundry scales into Spark. The question: whether a cross-source join is bounded by scaling the engine or by refusing at a measured capacity, and whether that bound is stated explicitly rather than reached by truncation. → `docs/spec/federation.md`.

(3) **The six-service split (OMS metadata / OSS read / Actions write / Funnel ingest) enforces read/write separation by topology** — reads and writes are different services, so the line is a service boundary. The question: whether read-only is drawn as a service boundary or as a capability of the execution path (a read-only connection plus a compile gate). → `docs/spec/nl2sql_runtime.md`.

(4) **Correction of a secondhand claim in this archive.** [Shifting the Enterprise Ontology Paradigm (251225)](../../ontology/251225_blog_enterprise_ontology_paradigm_semantic_web_to_palantir.md) names only OMS and OSS and attributes the layering to "a proprietary microservices architecture." This document is the primary source: six named services with a stated V1→V2 evolution. Cite this one for anything mechanical.
