# Reconcile Once, Write Anytime: A Trust-Tiered Librarian and a Multi-Agent Writer for Drift-Free, Point-in-Time Research

**Source** arXiv preprint · 2026-08-13 · [original](https://arxiv.org/abs/2608.12984) · Xing Zhang, Yanwei Cui, Guanghui Wang, Peiyang He (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The trust-tier taxonomy, the evidence-card schema, the claim-graph construction rules, the contradiction detector that produced the 6,845 count, and the QC validation protocol behind recall 1.0 / precision 1.0 are **unverified**.

## Abstract

The system separates a **maintained knowledge library** from **report writing**, and puts reconciliation entirely on the library side. The *Librarian* deterministically ingests timestamped sources into a **trust-tiered ontology** — evidence cards, a metric ledger, and a claim graph — so the store is a curated artifact rather than a query-time retrieval surface. The *Writer* is a multi-agent runtime that composes a contradiction-free, evidence-grounded report **at a specified knowledge cutoff**, which mechanically prevents look-ahead violations (citing a fact that did not yet exist at the report's stated date). The claimed result is that reconciling once at ingestion makes every downstream writer inherit consistency for free: **6,845 cross-section contradictions eliminated to zero**, **recall 1.0 and precision 1.0** on quality-control validation, **22/22 correct trust-tier selections versus 9/22 for baselines**, and model routing **3.7× faster than serial** while exceeding baseline quality.

## Progression
- **prev** [Zep: A Temporal Knowledge Graph Architecture for Agent Memory](250120_Paper_Zep_Temporal_Knowledge_Graph_Architecture_Agent_Memory.md) · 250120 — same point-in-time capability, retargeted from retrieval correctness to generated-artifact consistency
- **prev** [A Rule-Based Approach to Specifying Preferences over Conflicting Facts and Querying Inconsistent Knowledge Bases](../ontology/250811_Paper_Rule_Based_Preferences_Over_Conflicting_Facts_Querying_Inconsistent_Knowledge_Bases.md) · 250811 — CE-CONFLICT formal origin of priority orderings; Reconcile Once discharges the same authority ordering once at ingestion instead of as query-time repair
- **rival** [Beyond Memory Majority: Latent-Source Reasoning for Multi-Agent Memory Arbitration](260820_Paper_Beyond_Memory_Majority_Latent_Source_Reasoning_For_Multi_Agent_Memory_Arbitration.md) · 260820 — curator-declared trust tier as arbitration key vs. estimated evidence independence
- **rival** [When Stale Constraints Go Unchecked: Budgeted Verification Failures in Inherited Agent Memory](260826_Paper_When_Stale_Constraints_Go_Unchecked_Budgeted_Verification_Failures_In_Inherited_Agent_Memory.md) · 260826 — write-side trust tiering vs. read-side budgeted verification
- **peer** [Don't Ask the LLM to Track Freshness: A Deterministic Recipe for Memory Conflict Resolution](260531_Paper_Deterministic_Recipe_For_Memory_Conflict_Resolution.md) · 260531
