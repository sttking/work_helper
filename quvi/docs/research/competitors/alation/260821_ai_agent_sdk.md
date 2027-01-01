# Alation AI Agent SDK — the tool and agent surface, and who writes the SQL

## Overview
- **Vendor**: Alation
- **Product**: Alation AI Agent SDK 1.1.0, MCP server package 2.0.0 (Apache-2.0)
- **Subsystem**: agent-runtime
- **Doc URL**: https://github.com/Alation/alation-ai-agent-sdk — with https://github.com/Alation/alation-ai-agent-sdk/tree/main/guides/mcp
- **Repo clone**: `~/src/ref/alation-ai-agent-sdk`, `main` @ `61a80051` (2026-08-04); `python/core-sdk/pyproject.toml` declared `version = "1.0.0rc3"`; re-read upstream @ `ceac7b6ad` (2026-10-25), which declares `version = "1.0.0"`; re-read upstream @ `ffc8dd9fe` (2026-12-16, `#137`), which declares SDK `1.1.0` and `alation-ai-agent-mcp` `2.0.0`
- **Captured at**: 2026-12-16
- **Topics**: MCP server, STDIO and HTTP modes, sql_query_agent, catalog_context_search_agent, query_flow_agent, data quality tool, lineage tool, data products, signature creation, service account auth, Apache-2.0, deprecation, hosted MCP proxy, permission-aware tool discovery, custom MCP servers

## Summary
**Eight tools and four agents, shipped Apache-2.0, with `sql_query_agent` sitting in the same registry as the retrieval tools.** The SDK exists so that *"AI agents access and leverage metadata from the Alation Data Catalog"* — grounding a caller's agent in governed metadata *"to reduce hallucinations and improve accuracy."*

**Tools**: `alation_context` (dynamic object and property selection), `bulk_retrieval`, `data_quality_tool` — *"Identifies data quality issues within a SQL query"* — `get_custom_fields_definitions`, `get_data_products`, `get_data_sources_tool`, `get_signature_creation_instructions`, `lineage` (upstream and downstream graph resolution).

**Agents**: `catalog_context_search_agent` (*"dynamically constructs signatures for metadata discovery"* — the successor to the deprecated Context Tool), `custom_agent` (Alation Agent Studio integration), `query_flow_agent`, `sql_query_agent`.

> 🔁 **Corrected against the repo clone, 2026-08-21 — the two query agents are not what the tool names suggest.** `guides/agents/` states the split directly. **`query_flow_agent` is the one that executes**: *"leverages existing data products to create, optimize, and execute data source queries … capable of SQL query planning & execution, but is also able to determine the appropriate data sources to use by understanding data products,"* returning *"execution plans, and query output."* **`sql_query_agent` is the narrow one**: *"It differs from the Query Flow Agent in that it must be provided a data product. It will not look for data products to query,"* taking a required `data_product_id` and returning *"SQL queries, query analysis, optimization suggestions, and execution guidance."* An initial read of this file credited `sql_query_agent` with the executing role; it has the generating role, scoped to one pre-named data product.

Three packages — core (`alation-ai-agent-sdk`), MCP (`alation-ai-agent-mcp`), LangChain (`alation-ai-agent-langchain`). The MCP integration supports *"both traditional STDIO mode for direct MCP client connections and HTTP mode for web applications and API integrations."* Auth is *"Service Account Authentication (Recommended)"* via `client_id`/`client_secret`, with bearer-token and user-account modes available.

**Version 1.0.0 (2026-10-23), the first stable release**, after a release-candidate line that ran from 1.0.0rc3 (2026-01-02). The stable release notes add an `Ai-Surface` request header (default `sdk`) through which an integration identifies itself, redact secrets in auth objects' `repr()`, and harden the MCP server's certificate trust; the tool and agent registry is unchanged from the RC. Breaking changes inside the RC line removed `update_catalog_asset_metadata` and `check_job_status`; the deprecated Context Tool *"will be removed in February 2026"*.

**MCP 2.0.0 (2026-12-16) moves the MCP server's tool list off the package.** *"By default, both STDIO and HTTP modes discover tools from your instance's hosted `/ai/mcp/` endpoint. The server returns the tools available to the authenticated caller, including custom agents exposed through MCP. Tool calls use the same credentials and the hosted tool's schema."* The open package becomes a per-caller proxy: STDIO uses the configured service account, HTTP *"forwards each authenticated caller's bearer token,"* tool lists are not cached across callers, each call re-checks the caller's upstream list, and `--enabled-tools` / `--disabled-tools` *"can narrow the returned tools. They cannot grant access."* If the hosted endpoint is unavailable, discovery fails *"rather than a static fallback list."* Default tool names and schemas change to the hosted ones (*"the SDK's `catalog_context_search_agent` becomes `run_catalog_context_search`"*); the eight tools and four agents above remain only behind `--tool-source sdk`, kept as the rollback path. A **custom MCP server** at `/ai/mcp/<uuid>/` serves *"that server's selected tools and parameter bindings"* under the caller's permissions. The hosted tool list itself is not in the repository, so from this release the package no longer states the default tool surface, and whether it carries write tools is not visible here.

> ✅ **Dated commitment, checked 2026-08-21**: the Context Tool's February 2026 removal date has passed. Treat `catalog_context_search_agent` as the live surface and any archive reference to a "Context Tool" as historical.

## Snapshot context
Second of three Alation captures. Taken specifically to settle **who writes the SQL** — the question that decides whether Alation is a peer product or infrastructure beneath a competitor's agent, which is exactly the distinction [the Wren MCP capture](../wrenai/260819_mcp_server.md) turned on (17 context tools, client writes the SQL, Wren becomes infrastructure). Tests `docs/spec/nl2sql_runtime.md` and `docs/spec/mcp_server_forward.md`.

## Key Insights

### Alation is both infrastructure and agent, and it did not have to choose
The registry contains **retrieval tools for somebody else's agent** *and* **`query_flow_agent`**, which plans and executes. Wren OSS took the first position only (and could not take the second: no LLM dependency in the package). Denodo took the second. Alation ships both from one SDK, so the question "are they a peer or a substrate?" has the answer **both, and which one depends on the deal**. That is a strategically stronger position than either pure play, and it is the thing to internalize about this competitor.

### ⭐ The addressable unit is the **data product**, not the table
This is the correction the clone bought, and it moves Alation's position on the directory's main axis. Both query agents are defined in terms of **data products** — `sql_query_agent` requires one and refuses to search for one; `query_flow_agent` *"determine[s] the appropriate data sources to use by understanding data products."* The agent does not roam a schema. It selects among curated, governed units and queries inside them.

That is meaningfully closer to the composer camp than the [Aggregated Context API](260821_aggregated_context_api.md) suggests on its own, where the response is schemas, tables and columns. **Two different grounding units coexist in one product**: the context API exposes the catalog's physical vocabulary to any caller's agent, while Alation's own agents are bound to data products. The SQL is raw, but the *scope* is composed.

### `data_quality_tool` is a pre-flight deflection gate
The guide is explicit about when it runs and why: *"When invoked before query execution this pre-flight check can deflect problematic queries. Deflection improves response latency and saves compute cost. It offers a chance to rewrite queries avoiding bad tables."* It aggregates *"trust flags as well as open and native data quality"* into three buckets — **low / high / unknown**, where *"High data quality only exists with positive data quality checks and no warnings. Everything else falls into the unknown bucket"* — and ships a yaml/markdown compact mode to save tokens. Its stated purpose is to let the LLM *"assess how to qualify query results,"* and it extends past queries to *"notebooks or dashboards"* that depend on tables of concern.

### The removal of write tools is a signal
`update_catalog_asset_metadata` was **removed** as a breaking change in the 1.0 line. Whatever the reason, the shipped 1.0 surface is **read-and-query**, not read-and-author. Alation's agent grounds itself in the catalog; it does not, through this SDK, edit it.

### `lineage` as an agent tool
Upstream/downstream graph resolution exposed directly to the model. Combined with the AIOS lineage claim (*"Every figure traces back to its source, column by column, through every transformation"*), lineage is positioned as agent-consumable reasoning material, not just a governance display.

### Stable only since October, with the breaking changes made inside the RC line
The release-candidate line ran ten months (1.0.0rc3 on 2026-01-02, 1.0.0 on 2026-10-23), and the breaking changes and the deprecation window all fell inside it, so the stable 1.0 surface is the one that already dropped the write tools. The agent surface is newer than the marketing implies, but it is no longer a pre-release.

## Practical Takeaways
- The presence of both context tools and an own-agent in one SDK is the pattern to check on every competitor: it decides whether they compete with you or sell to whoever does.
- Removing write tools from a 1.0 is a decision about trust boundaries. Ask what replaced them before concluding the capability is missing.
- A tool that audits *the generated query* for data-quality problems is a cheap idea worth stealing regardless of what one thinks of the vendor.

## Related Posts
- [Aggregated Context API](260821_aggregated_context_api.md)
- [Agent Builder and AIOS](260821_agent_builder_aios.md)

## Competitive read

**(1) A minimal answering path over a larger registry — plus a pre-flight gate on the data, not the statement.** Alation's `query_flow_agent` path uses context retrieval plus planning and execution, against a registry that also offers lineage, data products and data quality. The registry is larger but the answering path is not. **The genuine addition is `data_quality_tool` as a pre-flight gate**: it asks *is the data underneath this statement trustworthy enough to answer from* — not *is this statement safe to run* — before execution, and lets the answer carry the verdict. Two questions: how many tools the answering path uses; and whether any gate before execution judges the data's trustworthiness rather than the statement's safety, or explains the query rather than qualifying its inputs. Worth posing as a question, not adopting as a feature. → `docs/spec/nl2sql_runtime.md`, `docs/spec/query_guard_and_predict_timeout.md`, `docs/spec/query_breakdown.md`.

**(2) The 1.0 SDK surface is read-and-query: the catalog-write tool was removed.** Alation's agent grounds itself in the catalog and does not, through this SDK, edit it — but see [the AIOS read](260821_agent_builder_aios.md), where the same company describes a correction loop that writes back into the context layer. The write path exists at the platform level; it is just not in this SDK. The question: whether an agent edits the same semantic layer the answering agent reads, and under what merge gate. → `docs/spec/agent_ops.md`, `docs/spec/sl_version.md`.

**(3) A read from Wren that transfers, and one that does not.** *"The generation seam is inverted"* — Wren supplies context and the client writes SQL — does **not** transfer to Alation, because `query_flow_agent` plans and executes. But the consequence drawn from it does, partly: a vendor whose accuracy depends on the caller's model cannot make a portable accuracy claim. Alation's *">90% accuracy"* ([Agent Builder](260821_agent_builder_aios.md)) is stated as an outcome customers *achieve* through evals on their own data with their own model, not as a benchmark of the product. **That is a per-deployment claim, not a portable one** — and it is closer to what an on-prem buyer wants to hear than a leaderboard is.

**(4) _DEFER on the MCP-server comparison — one-line cause: the SDK documents STDIO and HTTP transports but nothing captured shows a branch-scoped or approval-gated write path, so the governance-of-edits axis has nothing on the vendor's side to read._** → `docs/spec/mcp_server_forward.md`. What does transfer without it: Alation reaches the same three-move design as Cube only on transport, not on governance of edits. From MCP 2.0.0 the server also lists and runs only what the calling identity may use on the Alation instance, re-checked on every call, and a filter in the package can narrow that list but never widen it. The question this adds: whether the tool surface an outside agent is handed is fixed by the package or decided per caller by the platform's own permissions. → `docs/spec/mcp_server_forward.md`.
