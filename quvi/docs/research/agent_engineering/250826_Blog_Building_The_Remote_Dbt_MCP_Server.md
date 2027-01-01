# Building the Remote dbt MCP Server

**Source** dbt Labs · 2025-08-26 · [original](https://docs.getdbt.com/blog/building-the-remote-dbt-mcp-server) · Devon Fulcher (dbt Labs)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- dbt Labs hosts its semantic layer as a remote MCP server, so agents reach governed metrics over the standard tool seam — no local install, no raw SQL against the warehouse.
- Multi-tenancy comes from the transport, not the code: stateless Streamable HTTP plus per-request HTTP headers carrying user, environment and token.
- It proxies the open-source local tools under identical contracts instead of reimplementing them, and treats remote vs local as a workload split rather than substitutes.

## Progression
This post is the stage where the dbt camp's thesis of "making the semantic layer the data interface for LLMs" *meets the standard tool seam of MCP and gets implemented as a remote server*. dbt laid out the prototypical argument that placing the dbt Semantic Layer/MetricFlow as the LLM interface raises accuracy to ~83%, against the raw-SQL baseline established by [the data.world enterprise benchmark](../nl2sql/231113_Paper_Benchmark_Role_Of_Knowledge_Graphs_LLM_Accuracy_Enterprise_SQL.md) — 16.7% zero-shot on the DDL — rather than one dbt measured, and 「Why Your AI Will Fail Without a Semantic Layer」 reinforced that thesis, arguing AI cannot be trusted without governed metrics·standardization. Meanwhile, 「Building Agents with Model Context Protocol」 defined MCP as the standard tool/resource interface by which an agent reaches external capabilities. This post merges these two streams — dbt moves one step beyond "why you need a semantic layer" toward *how to deliver that layer to agents*, exposing `list_metrics`/`get_dimensions`/`query_metrics` as an MCP server and formalizing the remote (multi-tenant)/local (single-tenant) operating models.

- **next** [Deliver reliable AI with the dbt Semantic Layer and dbt MCP Server](../ontology/260205_blog_dbt_semantic_layer_mcp_server_reliable_ai.md) · 260205 — same dbt MCP line, reliable-AI context via MCP + semantic layer
