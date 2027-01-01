# Governance beyond security: knowledge, context & ontology on the lakehouse

**Source** Databricks · 2026-09-03 · [original](https://www.databricks.com/blog/governance-beyond-security-knowledge-context-ontology-lakehouse) · Srikanth Mandalapu, Travis Paulson, Bernie Kuan
**Difficulty** L2 · **Verdict** KEEP

## Summary

- Governance artifacts already produced for audit — classification tags, contracts, model cards, lineage — are read as the first draft of the enterprise ontology, not as overhead.
- The catalog becomes the runtime: build agents read instructions from Unity Catalog metadata, write evidence back, and halt fail-closed on anything the catalog does not describe.
- Each analytic agent binds to one certified data product with one named owner, and cataloged meaning is argued to let cheaper models match frontier accuracy.
