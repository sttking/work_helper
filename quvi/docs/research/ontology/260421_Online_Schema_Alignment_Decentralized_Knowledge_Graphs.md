# Demonstrating Online Schema Alignment in Decentralized Knowledge Graphs Querying

**Source** arXiv 2604.19205 · 2026-04-21 · [original](https://arxiv.org/abs/2604.19205) · Bryan-Elliott Tam, Pieter Colpaert, Ruben Taelman
**Difficulty** L2 · **Verdict** CORE
- **Authors' affiliation**: IDLab, Dept. Electronics and Information Systems — Ghent University – imec, Belgium

## Abstract

Decentralized Knowledge Graph (KG) querying integrates distributed data without centralization but is highly sensitive to vocabulary heterogeneity. Query issuers cannot realistically anticipate all vocabulary mismatches in advance, especially when alignment rules are local, scoped, or discovered at runtime. This **demo paper** presents an **online schema alignment** approach for Link Traversal Query Processing (LTQP): alignment rules are discovered, scoped, and applied dynamically during query execution while preserving traversal behavior. It is demonstrated on a decentralized social-media scenario through a web interface built on a Comunica-based LTQP engine. Source code, a CLI, and a reusable library are publicly available. The demonstration shows that online schema alignment recovers complete query results with low overhead, providing a practical foundation for web-scale reasoning in LTQP systems.

### Why prior schema alignment does not transfer to LTQP (§1)

The paper's actual novelty argument, which is a *compatibility* argument rather than a performance one:

- Existing work reasons over SPARQL endpoints (Hylar+), RDF streams, and schema alignment in SPARQL systems, but **all assume alignment rules are known and scoped a priori**. In a large decentralized network that assumption fails — both because ontology design is complex and because **provider-side modeling mistakes** are expected.
- The mismatch ladder the paper gives: even trivial inconsistencies (**HTTP vs. HTTPS `schema.org` vocabularies**) already force query rewriting with `UNION` clauses. Deeper ones are harder — providers conceptualizing responses as **"replies" vs. "comments"**, or representing the same attribute as a **literal in one pod and an IRI in another**.
- **Rule chaining is where prior approaches structurally break.** The two known options are (a) materializing intermediate KGs through multiple `CONSTRUCT` queries, which **loses awareness of previously traversed documents**, and (b) backchaining to produce a final query, which **fails to discover the intermediate resources needed for traversal**. Both are incompatible with LTQP, because in LTQP the intermediate data *is* the link graph you must walk. This is why the alignment has to happen inside the traversal loop rather than before or after it.

## Progression
