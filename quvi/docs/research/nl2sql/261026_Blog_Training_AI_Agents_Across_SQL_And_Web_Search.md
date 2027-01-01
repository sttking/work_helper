# Training AI Agents Across SQL & Web Search

**Source** Snowflake · 2026-10-26 · [original](https://www.snowflake.com/en/blog/engineering/hybridresearcher-deep-research-agents/) · Xiaodong Yu, Yuxiong He, Zhewei Yao
**Difficulty** L3 · **Verdict** CORE

## Summary
- Training on SQL-only, search-only or mixed trajectories does not teach the SQL↔web handoff; 79.5% of naively filtered teacher trajectories skipped any meaningful SQL query.
- HybridResearcher grows hybrid tasks from validated text-to-SQL or search seeds around a bridge entity, with membership, leakage and value-matters checks proving both sources are needed.
- SFT plus RL on a curated 0.7K set lifts a 4B model from 30.83 to 60.83 pass@8 on HybridDeepResearch-hard, above Qwen3.5-397B, and also raises Spider 2.0-lite.

## Progression
- **prev** [HybridDeepResearch: Enforcing Rigor Across SQL and Web Search for Enterprise Agents](260603_Blog_HybridDeepResearch_Enforcing_Rigor_Across_SQL_And_Web_Search.md) · 260603 — same Snowflake team: the benchmark diagnosed the SQL-web handoff failure, this trains the handoff with bridge-entity task synthesis
