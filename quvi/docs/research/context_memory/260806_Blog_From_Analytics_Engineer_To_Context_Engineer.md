# From analytics engineer to context engineer

**Source** dbt Labs · 2026-08-06 · [original](https://www.getdbt.com/blog/from-analytics-engineer-to-context-engineer) · Britton Stamper (dbt Labs)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Context production is reframed as an ELT job over unstructured sources, owned by the analytics engineer, with four steps: Compress, Enrich, Describe, Govern.
- **"Read once, write many"** — pay for the expensive LLM read once in cheap batch, then serve the modeled form to every agent.
- Token economics carry the argument: a 60-minute Gong call costs 50,000 tokens / $0.25 pulled live via MCP, against a few hundred tokens from a warehouse summary.

## Progression
This attaches to the dbt Labs semantic-layer / context-layer vendor thesis line and to the precompute-versus-live-pull axis in context engineering. [Open Source MetricFlow: Governed Metrics](../nl2sql/251218_blog_dbt_open_source_metricflow_governed_metrics.md) and 「WTF Is the Context Layer?」 hold the governed-context-layer thesis for *structured* data; 「OpenWiki Brains: General-Purpose Wiki Memory for Agents」 holds the scheduled-precompute-from-connectors pattern on a file-wiki substrate.

The claim-level delta is that the line moves **from governance and correctness of structured metrics to the token economics of unstructured context**: direct MCP pulls are argued to be roughly 20× wasteful, context production is an ELT job over unstructured sources, and the analytics-engineer role is reframed as its owner. That is a genuinely new argument with new data for this line, but it is an *n*th same-organization installment on a dense neighbourhood and an incremental extension of the governed-context-layer thesis, so it is ceiling-demoted from CORE to KEEP.

- **prev** [Context engineering is the new analytics engineering skill: a practical guide for dbt users](260616_Blog_Context_Engineering_Is_The_New_Analytics_Engineering_Skill_A_Practical_Guide_For_dbt_Users.md) · 260616 — same org, same reframe two months later and stronger, with its own token-economics data
- **peer** [Building an Internal Context Layer for AI Agents at Snowflake](260817_Blog_Building_An_Internal_Context_Layer_For_AI_Agents_At_Snowflake.md) · 260817
