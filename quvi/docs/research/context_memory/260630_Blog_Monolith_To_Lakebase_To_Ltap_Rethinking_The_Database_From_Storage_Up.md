# From monolith to Lakebase to LTAP: rethinking the database from storage up

**Source** Databricks · 2026-06-30 · [original](https://www.databricks.com/blog/lakebase-ltap-rethinking-database-storage) · Reynold Xin (Databricks)
**Difficulty** L3 · **Verdict** KEEP

## Summary
- The arc is monolith → Lakebase → LTAP: storage first disaggregates into a Paxos-replicated WAL service and a page cache that persists to object storage.
- LTAP's move is to transcode Postgres rows into Parquet during materialization, preserving exact Postgres type and MVCC semantics rather than approximating them.
- The thesis is one durable copy, both readers, no CDC — there is no list of replicated tables because there is no replication.

## Progression
This is a standalone item. It is a storage-systems design piece — WAL/data-file disaggregation, columnar transcoding at materialization, and LSN-merge reads — with no agent, memory, retrieval, or context-window content of its own; it earns a place in this collection only through the origin-vs-copy question it answers at the storage layer, which the Relevance section draws out. It does not build on a prior post in the collection.

