# Virtual Tables — Data Integration Architecture

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: data-integration
- **Doc URL**: https://www.palantir.com/docs/foundry/data-integration/virtual-tables
- **Captured at**: 2026-03-01
- **Topics**: Virtual Tables, compute pushdown, cross-source join, zero-copy, external data connection


## Summary
An official document describing the technical architecture of Foundry Virtual Tables. Virtual Tables act as a pointer that lets you query tables in external data platforms (BigQuery, Snowflake, etc.) directly without copying them into Foundry datasets. The key is the operating condition for compute pushdown: pushdown is possible **only between virtual tables of the same source**, and a join across different sources is handled by Foundry's Spark, which reads the data from both sides.

## Snapshot context
Whereas 「AIP Virtual Tables」 (a blog post) covered the business value and GA announcement of Virtual Tables, this official document specifies the exact operating conditions of compute pushdown and the technical constraints of cross-source joins.

## Key Insights

### The core concept of Virtual Tables
- A **pointer (abstraction layer)** to a table in an external source system
- Hides the complexity of the underlying storage format and platform
- Direct query without data replication — eliminates storage duplication

### Compute Pushdown conditions (key)

> "To use compute pushdown, all inputs and outputs must be virtual tables of the same source"

| Scenario | Condition | Execution location | Data movement |
|----------|------|-----------|------------|
| Join within the same source | BigQuery A + BigQuery B | **source platform** (pushdown) | none |
| Join across different sources | BigQuery A + Snowflake B | **Foundry Spark** | both → Spark |
| Join with a Foundry dataset | Parquet A + BigQuery B | **Foundry Spark** | BigQuery → Spark |

### The 3 levels of cross-source join

**1. Transform level (Pipeline Builder / Python Transforms)**
- Join across different sources: Spark reads data from both sources and joins in memory
- Join within the same source: executed on the source platform via compute pushdown

**2. Ontology level (Object Storage)**
- The Object Data Funnel **pre-loads each source's data into an index**
- The ontology query engine (OSv2) processes it on an index basis
- Hands off to Spark at large scale

**3. Contour / analytics-tool level**
- Performance optimization via predicate pushdown
- Supports 100+ source types

### Supported capabilities
- Compute pushdown (within the same source)
- Predicate pushdown (pushing filter conditions down)
- Pipeline Builder integration
- Use as an ontology Object Type backing source
- 100+ data connectors

## Practical Takeaways
- Compute pushdown is possible **only within the same source** — a cross-source join must go through Foundry Spark
- For performance optimization, it is advantageous to place frequently joined tables on the same source platform
- At the ontology level, the cross-source problem is bypassed by the Object Data Funnel's pre-materialization
- Virtual Tables provide the flexibility to change the data-lake vs. external-platform choice at runtime

## Related Posts
- [Foundry Object Backend Architecture](260301_foundry_object_backend_architecture.md)
- [Building with AIP: Data Tools for RAG/OAG](../../ontology/240207_Building_With_AIP_Data_Tools_RAG_OAG.md)


## Competitive read

Palantir's rule for where a cross-source join executes, read as one vendor's answer to a structural question.

(1) **"All inputs and outputs must be virtual tables of the same source" — cross-source pushdown does not exist, for Palantir either.** A cross-source join falls back to Foundry Spark reading both sides: decompose, fetch filtered slices, join in a common engine. A vendor with 100+ connectors reached that structural conclusion. The question: whether federation is done by cross-source pushdown or by materializing slices into a common engine. → `docs/spec/federation.md`.

(2) **The universal path beats the fast-but-narrow one.** 100+ connectors with pushdown confined to same-source is one trade: a single join path that works on every backend, instead of a second code path that is faster on a few. The question: whether to keep one universal materialization path or add an engine-native scanner that covers only some backends. → `docs/spec/federation.md`.

(3) **Substrate capacity: Foundry scales the common engine out into Spark.** The question: what happens when a federated join exceeds the common engine's budget — scale out, return a truncated result, or refuse — and whether that ceiling is a deployment choice following from the targeted footprint rather than an architectural error. → `docs/spec/federation.md`, `README.md`.

(4) **Ontology-level bypass, restated:** at the ontology tier Foundry does not solve cross-source at all — the Object Data Funnel pre-materializes so the problem never arises at query time. See [Object Backend Overview](260301_foundry_object_backend_architecture.md) for what that costs.
