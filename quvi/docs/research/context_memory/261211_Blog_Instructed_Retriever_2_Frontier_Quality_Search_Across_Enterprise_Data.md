# Instructed-Retriever-2: frontier-quality search across enterprise data

**Source** Databricks · 2026-12-11 · [original](https://www.databricks.com/blog/instructed-retriever-2-frontier-quality-search-across-enterprise-data) · Databricks AI Research Team (Databricks)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Databricks argues agents should hand search to one small dedicated model, called as a tool or sub-agent, that returns only top-ranked evidence rather than a frontier LLM at every search step.
- Instructed-Retriever-2 extends IR-1 past documents to workspace assets (lookalike tables, dashboards) and MCP-reached apps, trained once on ontology-synthesized questions and hard negatives.
- Wide & Deep search composes parallel and iterative test-time scaling; the post reports its 5×2 setting as the highest IR Search Index tested, still faster than Opus 5.5 and GPT-6.2 Sol.
