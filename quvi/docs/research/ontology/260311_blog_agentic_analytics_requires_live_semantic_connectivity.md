# AI Can't Run on Untrusted Data: Why Agentic Analytics Requires Live Semantic Connectivity

**Source** AtScale · 2026-03-11 · [original](https://www.atscale.com/blog/agentic-ai-live-semantic-connectivity/) · Dave Mariani (AtScale)
**Difficulty** L2 · **Verdict** CORE

## Summary
- AtScale's Dave Mariani names snapshot-based architecture — extracting from Snowflake into a second platform — as the root cause of agentic AI failure, and calls the result architectural debt.
- The alternative is a signal architecture: live semantic models querying the source directly, one metric definition, and governance enforced centrally rather than per consumption point.
- The load-bearing claim is about the consumer, not freshness: an analyst tolerates hours of latency and applies judgment; an autonomous agent takes the data at face value and acts on it.

## Progression
Right after Dave Mariani presented the reference architecture of AtScale MCP Server + Databricks Agent Bricks in [Autonomous AI Without a Semantic Layer Is Just Expensive Guessing (260305)](260305_blog_autonomous_ai_without_semantic_layer_expensive_guessing.md), this post deepens **why live connectivity is essential** from a data-architecture perspective. Where the previous article argued that "you must have a semantic layer," this article argues that "even with a semantic layer, it is useless if you put it on top of a snapshot." In the same vein as 「AIP Virtual Tables (240603)」, where Palantir presented a pattern of accessing external data via virtual tables without replication, AtScale argues for an architecture in which the live semantic model queries the source data platform directly.

- **prev** [Ontology: Finding Meaning in Data](230414_Ontology_Finding_Meaning_In_Data.md) · 230414
- **prev** [Autonomous AI Without a Semantic Layer Is Just Expensive Guessing](260305_blog_autonomous_ai_without_semantic_layer_expensive_guessing.md) · 260305
- **see also** [Ontology-Grounded Reasoning with Cortex Agents](260525_blog_snowflake_ontology_grounded_cortex_agents.md) · 260525
- **theoretical_motivation** [The Catalog Linked Database Diaries: On Freshness and Writes](260326_Blog_The_Catalog_Linked_Database_Diaries_On_Freshness_And_Writes.md) · 260326
