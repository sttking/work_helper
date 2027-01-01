# Authored context for BigQuery data agents — descriptions, glossaries, relationships and verified queries

## Overview
- **Vendor**: Google Cloud
- **Product**: Conversational Analytics API — BigQuery data agents (also surfaced as *Conversational analytics in BigQuery*, Agent Catalog)
- **Subsystem**: agent-context-authoring
- **Doc URL**: https://docs.cloud.google.com/gemini/data-agents/conversational-analytics-api/data-agent-authored-context-bq — with [Conversational analytics overview (BigQuery)](https://docs.cloud.google.com/bigquery/docs/conversational-analytics) and [Create data agents](https://docs.cloud.google.com/bigquery/docs/create-data-agents)
- **Captured at**: 2026-08-21
- **Repo cross-read**: `genai-toolbox` @ `6d46c5f39` (2026-10-15), on the 2026-10-17 `competitor-sync` — the data-agent write tools added below
- **Topics**: authored context, structured context, system instructions, synonyms, tags, example_queries, matched_query, parameterized verified queries, relationships, glossaries, user_functions/UDFs, knowledge sources, 100-source limit

## Summary
The grounding substrate for a SQL-writing Google data agent, and it is **descriptive, not role-binding**. *"Authored context is guidance that data agent owners can provide to shape the behavior of a data agent and to refine the API's responses."* It is optional — *"providing robust context enables the agent to give more accurate and relevant responses"* — and it arrives in two layers.

**Structured context** annotates the schema. Tables carry `description`, `synonyms` and `tags`; each column under `fields` carries the same three. Alongside them sit **`example_queries`** (a natural-language question paired with the SQL that answers it) and **`user_functions`** (customer BigQuery routines, given by `routineReference` plus a `description`, that the agent may *"use them if they're needed to answer a question"*).

**System instructions** are a separate YAML document with five top-level keys: `system_instruction` (role and persona), `tables` (supplemental business logic, including default `aggregations`), `relationships` (`relationship_type`, `join_type`, `left_table`, `right_table`, `relationship_columns`), `glossaries` (`term`, `description`, `synonyms`), and `additional_descriptions` for anything the other keys do not cover.

**The load-bearing behavior is in `example_queries`.** *"If a user's question semantically matches a defined example query, the agent might execute that query directly rather than by generating a new one"* — and when that happens *"the API response includes a `matched_query` object to indicate that a verified query was used."* They may be parameterized: `{state}` in the natural-language question, BigQuery named-parameter syntax `@state` in the SQL.

On the console side the same agent is assembled from **knowledge sources** — tables, views, graphs, and UDFs (marked `fx`) — capped at **100 knowledge sources per agent**, with one graph per agent. Data agents **cannot perform write operations, run DML, or invoke remote functions.** The console context layers mirror the API's: custom table and field descriptions, agent instructions, **verified queries** (including parameterized ones), and glossary terms drawn from Knowledge Catalog or defined in BigQuery.

## Snapshot context
The context half of [the Conversational Analytics API](260821_conversational_analytics_api_overview.md) — captured together because the overview establishes *that* the agent writes SQL and this page establishes *what it writes SQL against*, which is the half that decides whether the comparison to `docs/spec/semantic_layer.md` is real. Reads against [Cortex Analyst's semantic YAML](../snowflake/260814_cortex_analyst_overview.md), [Genie curation](../databricks/260814_genie_curation_best_practices.md) and [LookML](../looker/260814_lookml_terms_and_concepts.md), which is the same vendor's binding layer.

## Key Insights

### ⭐ No query-role classification anywhere in the schema
Nothing in structured context declares a column a metric or a dimension. The three annotations are `description`, `synonyms` and `tags`, and they are identical at table and column level. The only aggregation signal is `aggregations` inside the *system instructions'* `tables` block — supplemental business logic phrased as default behavior, not a constraint that decides which clause a column may occupy.

Google's own LookML does the opposite, and binds ([LookML terms and concepts](../looker/260814_lookml_terms_and_concepts.md)): a field is declared a dimension, a measure or a filter, and that fixes its clause.

### Verified queries can bypass generation entirely
A semantic match to a stored `example_query` lets the agent *execute the stored SQL instead of writing new SQL*, and the response says so via `matched_query`. Parameterization makes one stored query cover a family of questions. This is answer reuse at runtime, in the request path, with a disclosure field attached.

### Joins are declared as context, not compiled
`relationships` names `left_table`, `right_table`, `relationship_columns`, a `relationship_type` and a `join_type`. The agent is told how tables relate and then writes the SQL; nothing composes the join for it.

### The agent can be pointed at customer-authored SQL
`user_functions` hands the agent BigQuery UDFs by reference with a natural-language description of what they do. Business logic the customer already encoded as a routine becomes callable vocabulary — reuse of an artifact that lives *in the customer's warehouse*.

### Glossaries are a first-class layer
`term` / `description` / `synonyms`, separate from the schema annotations, and on the console side sourced from Knowledge Catalog or defined in BigQuery. Business vocabulary is modeled as its own object rather than crammed into column descriptions.

### 100 knowledge sources, and selection is not security
The console caps an agent at 100 knowledge sources. Separately, the known-limitations page states that agents access data using the *user's* credentials and that table selection *"isn't a security setting"* — users may reach unintended tables if their database permissions are broader.

### Read-only by construction
No write operations, no DML, no remote functions. Whatever else the agent does, it does not modify the warehouse.

### The context is writable over MCP (repo-sourced, added 2026-10-17)
`googleapis/genai-toolbox` `#3685` (on `main` since 2026-10-13) adds three tools to the prebuilt `conversational_analytics_tools` toolset, beside `list_accessible_data_agents`, `get_data_agent_info` and `ask_data_agent`. `create_data_agent` takes an ID and the DataAgent resource as JSON (data source references and `systemInstruction` under `publishedContext` in the documented example). `update_data_agent` is a PATCH with a caller-written `update_mask` (*"e.g. `dataAnalyticsAgent.publishedContext.systemInstruction`"*). `delete_data_agent` removes the agent. Each polls the long-running operation for up to 60 seconds. Project and location come from operator config, not from the model. A new source flag, `readOnly`, *"suppresses write-capable tools (such as those that create, update, or delete data agents)"*; it defaults to `false` on a hand-declared source and to `true` in the prebuilt config. Neither tool's documentation mentions the staging context the API also keeps ([limits](260821_ca_api_limits_quotas_and_cost_gate.md)). The call runs as the server's own credentials unless `useClientOAuth` forwards the caller's token.

## Practical Takeaways
- The industry's grounding vocabulary is converging hard: description + synonyms + tags + examples + glossary + declared joins. Four vendors now ship almost that exact list.
- Making the *match* observable (`matched_query`) is the design detail worth stealing from this page — reuse is only safe if the caller can tell it happened.
- "Table selection isn't a security setting" is an unusually honest sentence in vendor documentation, and it names the seam where an agent product ends and the customer's permission model begins.
- A per-agent cap of 100 sources is a curation boundary in the same family as Genie's 30-table limit: the vendor's answer to catalog scale is a ceiling, not a retriever.

## Related Posts
- [Conversational Analytics API overview](260821_conversational_analytics_api_overview.md)
- [Cortex Analyst overview (Snowflake)](../snowflake/260814_cortex_analyst_overview.md)
- [Curate an effective Genie Agent (Databricks)](../databricks/260814_genie_curation_best_practices.md)
- [Aggregated Context API (Alation)](../alation/260821_aggregated_context_api.md)
- [LookML terms and concepts](../looker/260814_lookml_terms_and_concepts.md)

## Competitive read

**(1) ⭐ The two-family split now runs *inside a single vendor*, which is the strongest form the evidence has taken.** [AGENTS.md](../AGENTS.md) records the split as BI-lineage semantic layers (dbt/Cube/LookML/Palantir) binding the metric/dimension role *because they compose the SQL*, against LLM-era catalogs (Snowflake/Databricks/Wren) treating it as optional annotation *because the agent writes the SQL*. **Google sits on both sides at once**: LookML binds, BigQuery authored context does not classify at all. That removes the last plausible confound — it is not lineage, not company culture, and not model vintage — and puts a within-vendor control behind the conclusion this directory already reached. The question: whether a query role is fixed at the schema layer or decided at query time. → `docs/spec/semantic_layer.md`.

**(2) ⭐ The fifth vendor with runtime answer reuse, and the first that documents bypassing generation.** Verified/saved queries now appear at Snowflake, dbt, Looker, Alation and Google. Google's is the sharpest: on a semantic match the stored SQL *runs instead of* new SQL being written, with `matched_query` disclosing it. The question: what curated, operator-adjudicated gold SQL is spent on — evaluation and retriever tuning only, or also serving answers at runtime. "Should curated gold SQL also serve answers at runtime?" has been logged here as a question not yet posed; **at five vendors it is no longer a curiosity, it is a gap in the shortlist comparison.** → `docs/spec/suggestion.md`, `docs/spec/semantic_layer_retrieval.md`.

Two further questions sit under it. *Semantic match is a judgment*: is answering a new question with an old query, because it looked similar, the failure of running well while being plausibly wrong — and is that failure the one the product names as its worst? And if a gold set is built deliberately without seeing catalog curation, so that it stays independent of the thing it judges, does reusing it as a runtime answer path couple the judge to the judged? **The honest position is that this is a real capability gap with a real reason for the absence, and both should be stated** rather than the question continuing to be omitted. → `README.md`, `docs/spec/suggestion.md`.

**(3) Reusable SQL logic lives as a routine inside the customer's warehouse.** `user_functions` gives the agent named, described, reusable SQL logic by `routineReference` — business logic the customer already encoded as a UDF, called from the warehouse it lives in. The question: where reusable SQL logic lives — a routine in the customer's warehouse, or a catalog object the agent reads in its prompt and inlines — and whether the product may ask the customer to create anything in their environment at all. The buyer's question *"can you use the business logic already in the warehouse?"* has a positive answer either way; what differs is whether it is answered by curation or by installation. → `docs/spec/semantic_layer.md`, `README.md`.

**(4) Joins are hints, in a fixed tuple.** `relationships` declares how tables relate — `left_table`, `right_table`, `relationship_columns`, a `relationship_type` and a `join_type` — and lets the agent write the join; nothing composes it. The tuple's shape is fixed, so CROSS/NATURAL/USING/LATERAL/non-equi joins have no uniform expression in it. The question: whether joins are recommendation hints or auto-applied, and what shape a hint takes — a fixed tuple or a single SQL fragment. → `docs/spec/semantic_layer.md`.

**(5) Catalog scale is answered by a ceiling: 100 knowledge sources per agent** (Databricks Genie: 30). A ceiling and a retriever answer the same question — *what reaches the prompt* — and the ceiling makes the customer do the curation by deletion. The question: whether catalog scale is handled by a cap the customer curates under, or by tiered exposure with a retriever, and whether column exposure is ever retrieved. **This is the cleanest technical comparison in the batch for a large-estate buyer**, and unlike the accuracy story it is checkable from the vendor's own published limits. → `docs/spec/semantic_layer_retrieval.md`.

**(6) *"Table selection isn't a security setting."*** The agent runs as the user, and the data boundary is the database's, not the agent's — Google refuses to be the enforcement point. What fills the hole is the caller's Google Cloud credentials, which presumes the identity system is Google's. The question: whether the product owns permission values or judgment at all, and what it presumes about the identity system that does. In a segregated estate that presumption is the whole answer. → `docs/spec/access_shaping.md`, `docs/spec/proxy.md`.

**(7) The context became writable by an outside agent, and the gate is a deployment switch.** Google's MCP Toolbox now lets a calling agent create, update and delete a data agent, and the documented update mask targets `publishedContext` — the context the live agent answers from — although the API also keeps a staging context. What the server enforces is a source-level `readOnly` that removes the write tools altogether (on in the prebuilt config, off on a hand-declared source), plus whichever credentials the call runs as. The question: whether an outside agent's edit to the context an answering agent reads can reach that agent without a person's decision, and whether the boundary sits per edit (a review) or per deployment (a switch). → `docs/research/competitors/COMPARISONS.md`, `docs/spec/mcp_server_forward.md`.
