# Sharing catalog metadata across data platforms, engines, and agents

**Source** Databricks · 2026-11-24 · [original](https://www.databricks.com/blog/sharing-catalog-metadata-across-data-platforms-engines-and-agents) · Daniel Weeks, Andrei Tserakhau, Jason Reid, Michelle Leon, Alex Jiang
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Databricks and the Iceberg community add an optional `labels` field (string key-value pairs) to the REST LoadTable response, carrying table- and column-level ownership, purpose and sensitivity.
- The standard fixes the format, not the vocabulary: consumers decide whether labels drive discovery, agent context, or a locally enforced masking rule. PyIceberg 0.13 reads them.
- Unity Catalog exposes its tags this way via Tag Exchange (Beta); Google Cloud, Salesforce, Atlan, Collibra, DataHub, Immuta and others are named as aligned. No measurements are given.
