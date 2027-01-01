# About dbt Model Context Protocol (MCP) server

## Overview
- **Vendor**: dbt Labs
- **Product**: dbt Platform (remote MCP) / dbt-mcp (self-hosted)
- **Subsystem**: mcp
- **Doc URL**: https://docs.getdbt.com/docs/dbt-ai/about-mcp
- **Captured at**: 2026-08-14
- **Topics**: MCP server, governed access, query_metrics, text_to_sql, execute_sql, get_dimensions, get_metrics_compiled_sql, Discovery API, self-hosted vs remote, rate limits, no data retention

## Summary
dbt's agent surface. The server "provides a standardized framework that lets you integrate AI applications with dbt-managed data assets," exposing project metadata, Semantic Layer queries, and — decisively — **both a governed metric-query path and a raw text-to-SQL path, side by side**. `query_metrics` executes metric queries with filters and grouping; `text_to_sql` "generates SQL from natural language using project context" and `execute_sql` runs it. Two deployments: self-hosted (`uvx dbt-mcp`, full CLI access, dev-oriented) and remote (HTTP, no install, consumption-oriented). Read-only with respect to production data: the server "doesn't store or retain any production data or job run results."

## Snapshot context
The consumption surface for the semantic models defined in the [legacy spec](260814_semantic_models_spec.md) and the [latest YAML spec](260814_latest_yaml_metrics_spec.md) — and the only doc in this batch that answers what a *consumer* may ask for, which the authoring specs leave open. The tool list is auto-generated: "A full list of tools is available for your MCP server and is auto-fetched from the dbt MCP server README on GitHub when the docs are built, so it stays in sync with each release" (`/docs/dbt-ai/mcp-available-tools`) — so the inventory below is a snapshot of a moving list, more than usually so.

## Key Insights

### ⭐ The Semantic Layer did not replace text-to-SQL — dbt ships both
> "The MCP server provides access to dbt Wizard, dbt CLI, API, the Discovery API, and Semantic Layer. It provides access to private APIs, **text-to-SQL, and SQL execution**."

| Category | Tool | Description (verbatim) |
|---|---|---|
| **SQL** | `execute_sql` | "Executes SQL on dbt Platform infrastructure with Semantic Layer support." |
| | `text_to_sql` | "Generates SQL from natural language using project context." |
| **Semantic Layer** | `query_metrics` | "Executes metric queries with filtering and grouping options." |
| | `list_metrics` | "Retrieves all defined metrics." |
| | `get_dimensions` | "Gets dimensions for specified metrics." |
| | `get_entities` | "Gets entities for specified metrics." |
| | `get_dimension_values` | "Gets distinct values for a dimension; option to scope to specific metrics." |
| | `get_metrics_compiled_sql` | "Returns compiled SQL for metrics without executing the query." |
| | `list_saved_queries` | "Retrieves all saved queries." |

The company whose entire product thesis is the semantic layer ships a text-to-SQL tool in the same catalog, on the same server, to the same agent.

### The dimension surface is scoped to metrics — the split is binding at consumption
`get_dimensions` "gets dimensions **for specified metrics**"; `get_entities` likewise. There is no "list columns of a model" tool on the Semantic Layer path. A consumer's query space is *metric × its dimensions*, which is what makes dbt's schema-time classification enforceable rather than advisory — the authoring specs never say this, and the tool signatures do. (The escape from that space is not a wider Semantic Layer query; it is `execute_sql`.)

### Compiled SQL without execution
`get_metrics_compiled_sql` — "Returns compiled SQL for metrics without executing the query" — is the composer's transparency surface: the agent (or a human) can see what MetricFlow *would* run.

### Discovery is a lineage-and-health graph, not just a catalog
`get_lineage` ("full lineage graph (ancestors and descendants) with type and depth filtering"), `get_model_health` ("run status, test results, and upstream source freshness"), `get_model_performance`, `get_related_models` ("Finds similar models using **semantic search**"), and `get_node_details` (one tool for every resource type, having absorbed eight deprecated per-type tools). `search` is marked "\[Alpha\]… (not generally available)."

### Deployment split by *use case*, not by scale
| | Self-hosted | Remote |
|---|---|---|
| dbt CLI commands (`run`/`build`/`test`) | ✅ | ❌ |
| Codegen tools | ✅ | ❌ |
| Semantic Layer / SQL / Discovery / Admin / Fusion / Docs | ✅ | ✅ |

Self-hosted is "best for development workflows (authoring models, tests, documentation)"; remote is "ideal for data consumption use cases," available on all plans, no install.

### Governance and retention
> "The dbt MCP server doesn't store or retain any production data or job run results. It's a read-only access layer that reads metadata, job results, and Semantic Layer data from the dbt platform in real time when a tool is called."

> "Remote MCP uses the same default global API rate limit as other dbt APIs (5,000 requests per minute per IP)."

Auth is OAuth or token. "Governed" here means authenticated, consistent across clients, and policy-inherited from the dbt platform — not that the tool set is narrowed.

### A curiosity worth keeping
`get_product_doc_pages` and `search_product_docs` expose docs.getdbt.com itself as tools, and `get_mcp_server_version`/`get_mcp_server_branch` let the agent introspect the server it is talking to.

## Practical Takeaways
- A tool catalog is a stronger statement of a product's real position than its marketing page: the authoring docs argue for governed metrics, and the catalog quietly concedes that agents also need raw SQL.
- Scoping discovery tools to a parent object (`get_dimensions` *for metrics*) is how a schema-time classification becomes enforceable at runtime without a separate policy check.
- Collapsing eight per-type detail tools into one `get_node_details` answers a pressure every agent tool set faces — per-type tool proliferation is a recurring agent-surface failure mode (compare the tool count at `docs/spec/nl2sql_runtime.md`).
- "Returns compiled SQL without executing" is a cheap, high-value transparency primitive for any system that generates queries on the user's behalf.

## Related Posts
- [Cortex Analyst overview (Snowflake)](../snowflake/260814_cortex_analyst_overview.md)
- [Genie agent setup (Databricks)](../databricks/260814_genie_agent_setup.md)

## Competitive read

Five vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor. The most useful of the five does not come from a benchmark — it comes from a tool list.

(1) **⭐ The strongest semantic-layer vendor in the market does not believe the semantic layer replaces text-to-SQL.** The batch's live counter-case is [ThoughtSpot](../thoughtspot/260814_spotter_semantic_layer.md), which claims deterministic query generation and *no* text-to-SQL; dbt refuses to take either end: `query_metrics` and `text_to_sql`/`execute_sql` sit in one catalog handed to one agent. That is the strongest available evidence that the question is not "which architecture wins" but "which surface answers which question" — the governed path is a *subset* of what an agent needs, and dbt reached that conclusion while owning the governed path. The question this decides: whether a raw-SQL agent on a curated catalog is a deviation from the semantic-layer consensus or is what the semantic-layer vendor itself ships. → `docs/research/competitors/COMPARISONS.md`.

(2) **Arbitrary SQL is exposed as a tool, as `execute_sql`.** dbt's client is a developer's IDE agent against a warehouse it already has credentials for, reached over OAuth or token, with no data retained server-side. Whether that is the right boundary turns on **who the client is** — an agent that already holds the warehouse's credentials, or an outside agent reaching into an install where egress is the whole risk — and dbt is the counter-precedent to cite whenever a "curated capabilities, never the raw engine" invariant is re-litigated. The question: whether raw SQL execution is ever exposed to an outside agent as a tool, or only a question→answer capability that wraps execution. → `docs/spec/mcp_server_forward.md`.

(3) **Compiled SQL without execution.** `get_metrics_compiled_sql` returns what would run, before it runs — and it is trivially exact because the SQL is *generated from* a declarative query. That is the composer's one structural advantage over a raw-SQL agent: a system can only compile what it composed, and a decomposition derived backward from raw SQL cannot be lossless once CTEs, UNIONs or multi-level subqueries appear. Not a gap to close by imitation, but the asymmetry names *why* a post hoc breakdown is weaker. The question: whether "what will run" can be shown before execution or only decomposed after it, and how much fidelity the post hoc form gives up. → `docs/spec/query_breakdown.md`.

(4) **`get_related_models` reaches for embeddings.** "Finds similar models using semantic search" — the same problem as narrowing hundreds of models to a top-K for table selection, answered with a vector index. A second vendor after [Wren's embedded LanceDB](../wrenai/260814_architecture.md) to take that route, but a weaker datapoint: dbt is cloud-hosted, so it says nothing about the air-gapped case, and only the cardinality argument is in play. The question: whether model retrieval at catalog scale needs a vector store at all, and what harness — recall@K on gold SQL — would settle it. → `docs/spec/semantic_layer_retrieval.md`.

(5) **The dbt Semantic Layer's own answer to "what is a saved query" is the Verified Query pattern again.** `list_saved_queries` puts dbt alongside [Snowflake's verified query repository](../snowflake/260814_verified_query_repository.md) and Looker's verified queries: three vendors now ship curated `(question, query)` pairs for runtime reuse. The question: whether a curated gold set is a runtime answer cache or evaluation and tuning material. `Q?: does curated gold SQL also serve answers at runtime?` → `docs/spec/suggestion.md`.
