# Architecture

## Overview
- **Vendor**: Wren AI
- **Product**: Wren AI OSS
- **Subsystem**: architecture
- **Doc URL**: https://docs.getwren.ai/oss/reference/architecture
- **Captured at**: 2026-08-14
- **Topics**: wren-core, Agent Skills, Wren CLI, LanceDB, vector retrieval, query_history, schema_items, sqlglot, dry-plan, connectors, memory layer

## Summary
The component map of Wren AI OSS; the other side of its request flow is read at `docs/spec/nl2sql_runtime.md`. A question flows: **memory retrieves similar accepted NL→SQL pairs and relevant schema → the agent writes SQL against MDL objects → Wren dry-plans, validates or executes → the agent repairs or asks for clarification → the confirmed answer is written back into memory.** Retrieval runs on a **LanceDB vector store** holding two collections (`schema_items`, `query_history`) with `sentence-transformers` embeddings. SQL planning uses **sqlglot** plus a CTE rewriter over the Rust `wren-core` engine.

> ⚠️ **Correction (2026-08-19).** This document records retrieval as running on a **LanceDB vector store**, and the Competitive read below argues from that. The vendor's [memory-system doc](260819_memory_system.md), fetched five days later, states that **LanceDB is an optional `memory` extra and the shipped default is a zero-dependency grep backend** — lexical token overlap and substring over `knowledge/sql/*.md`, with schema search unavailable on that path. Point (2) of the read below, which argued from LanceDB being the shipped backend, **does not survive** and is superseded by [Memory system §Competitive read (2)](260819_memory_system.md), where the evidence runs the other way. Either the product moved in those five days or this capture generalized from the extra to the default; the rest of this file is unaffected.

> ⚠️ **Scope correction (2026-08-20).** The component map below is **Wren OSS**. Wren AI is open core: GenBI UI/dashboards, GenBI Apps, **Agentic Mode**, AI-assisted context preparation, RLS/CLS and air-gapped deployment are commercial. The request flow recorded here — where step 4 is *"the agent writes SQL"* and that agent is the caller's — is the free tier's flow; the OSS package ships no LLM dependency, so it could not be otherwise. See [Open core boundary](260820_open_core_boundary.md).

## Snapshot context
The runtime consuming the catalog defined in [What is Modeling Definition Language (MDL)?](260814_mdl_modeling_definition_language.md). Where [ThoughtSpot](../thoughtspot/260814_spotter_semantic_layer.md) removes SQL authorship from the model entirely, this document shows an agent-writes-SQL runtime with an explicit memory layer.

> 📌 **Repo context added 2026-08-20** (source: local clone at `~/src/ref/WrenAI`, `main` @ `2e87902e` 2026-08-19; not in any vendor doc examined). **The component map above is Wren's *second* product.** On **2026-05-04** commit `4efc3245` removed `wren-ai-service/` and `wren-ui/` from `main` — 810 files, −161,579 lines — and the README dates the announcement **2026-05-07**. What was removed is the Docker-based, chat-first BI application; it is preserved on branch **`legacy/v1`** (tag `v1-final`), renamed **"Wren GenBI Classic,"** and still receives commits (`ce9ed54c`, 2026-08-18, a dependabot sweep; `c900cd81`, "release legacy GenBI 0.29.2"). In the same move **`Canner/wren-engine` was folded in under `core/`** and that repo is now GitHub-archived.
>
> **Why this matters for reading the archive, not just this file.** Every Wren entry in `nl2sql/` predating May 2026 — [The Missing Context Layer (260402)](../../nl2sql/260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md) — describes GenBI Classic, a product line that has since been branched off. The CLI/MDL/skills runtime in this file replaced it. Those documents are not wrong about what they observed; they are about a different artifact than the one the 260819 captures examine, and the two should not be read as one progression.
>
> **It also settles the LanceDB discrepancy flagged above.** The two hypotheses were "the product moved in those five days" or "this capture generalized from the extra to the default." The repo says the second: `core/wren/pyproject.toml` declares `memory = ["lancedb>=0.6", "sentence-transformers>=3.0.0"]` as an **optional extra**, and `tests/test_cli_memory_detection.py` asserts `"lancedb leaked into CLI startup"` must never happen — the dependency is deliberately kept off the default path. Nothing moved; the 2026-08-14 capture read an available backend as the shipped one.

## Key Insights

### Components
| Component | Job |
|---|---|
| **Agent Skills** | Markdown workflows guiding AI agents through Wren operations safely |
| **Wren CLI** | main interface for agents and developers; discovers projects, resolves profiles, routes commands |
| **Project Context** | portable package — MDL files, knowledge base, compiled manifest, memory index |
| **Wren Python SDK** | exposes the plan-and-execute pipeline; a thin Typer wrapper over the CLI |
| **SQL Planning** | transforms modeled SQL into executable SQL via **sqlglot**, a CTE rewriter, and wren-core |
| **wren-core** | Rust semantic engine — MDL state, manifest extraction, calculated fields, relationships |
| **Connectors** | execute planned SQL against target databases behind a common interface |
| **Memory Layer** | LanceDB-backed retrieval over `schema_items` and `query_history` |

### The request flow
1. User asks a business question
2. A skill selects the query workflow
3. **Memory retrieves similar accepted NL→SQL pairs** and relevant schema/instructions
4. The agent writes SQL against MDL objects
5. Wren AI **dry-plans, validates, or executes**
6. The agent **repairs, or requests clarification**
7. The confirmed answer is **stored back into memory**

### Memory is a vector store, and it holds usage
- **LanceDB**, two collections: `schema_items` (models, columns, relationships, views, cubes, instructions) and `query_history` (**confirmed** natural-language→SQL pairs).
- Embeddings via `sentence-transformers`.
- **"Memory turns usage into behavioral context. Each confirmed query can become a future example."**
- The memory layer is described as **"derived, optional."**

### Stated positions
> **"Wren AI is built as an open context layer for agents."**

> **"Text-to-SQL does not become reliable because one metadata field is present or one prompt is clever."** — correctness needs multiple pillars working together.

> **"Skills sit above the CLI. They do not hide the primitives; they help the agent use them in the right order."**

> "That separation is what makes Wren AI portable, inspectable, and agent-native."

### Coverage
PostgreSQL, MySQL, BigQuery, Snowflake, DuckDB, ClickHouse, Trino, SQL Server, Databricks, Redshift, Oracle, Athena, Apache Spark, "and more." No numeric limits stated anywhere.

## Practical Takeaways
- A three-way execution mode (dry-plan / validate / execute) is apparently a natural shape for this product class rather than one vendor's idiosyncrasy. → `docs/spec/nl2sql_runtime.md`.
- Storing *confirmed* NL→SQL pairs and retrieving them as examples closes a usage→accuracy loop with no training step.
- Keeping the memory layer "derived, optional" means the system must remain correct with it switched off — a useful discipline for any accumulated-context feature.
- sqlglot as the SQL-manipulation substrate is now visible in two independent products.

## Related Posts
- [What is Modeling Definition Language (MDL)?](260814_mdl_modeling_definition_language.md)
- [Cortex Analyst Verified Query Repository](../snowflake/260814_verified_query_repository.md)
- [Curate an effective Genie Agent](../databricks/260814_genie_curation_best_practices.md)

## Competitive read

Six vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

⭐ **The one structural disagreement this capture recorded (a vector store) is the most informative datapoint in the batch — subject to the 2026-08-19 correction above.**

(1) **The request flow: retrieve context → agent writes SQL → dry-plan/validate/execute → repair or ask for clarification → store the confirmed result.** Five steps, each owned by a named component, and step 4 is raw SQL against MDL objects rather than a query-plan DSL. The question this decides: whether the shape of an agent-writes-SQL runtime is the domain's or one team's taste — answered by counting how many of these steps have a counterpart at the anchor; the differences that survive that count are the real design choices rather than accidents. → `docs/spec/nl2sql_runtime.md`, `docs/spec/semantic_layer_retrieval.md`, `docs/spec/nl2sql_runtime.md`, `docs/spec/suggestion.md`.

(2) **⭐ Retrieval, as captured here, runs on LanceDB with sentence-transformers embeddings over both schema items and query history.** Because Wren is **open source and embeddable**, an embedded vector store is evidently not by itself an air-gap problem or an operational burden; what that leaves untouched and unmeasured is whether the cardinality of a semantic layer justifies one, and whether a lexical recall miss ever occurs that would. (Per the correction above, LanceDB is an optional extra and the shipped default is a grep backend — [Memory system §Competitive read (2)](260819_memory_system.md) carries the current reading.) The question: whether a vector store is warranted at semantic-layer cardinality, and what evidence would warrant it. `Q?: on a deployment's gold set, does embedding retrieval beat a tuned lexical retriever at the operating K — and is the delta larger than a held-out auto-tuner gain?` → `docs/spec/semantic_layer_retrieval.md`, `docs/spec/code_mapping.md`.

(3) **`query_history` holds *confirmed* pairs — "Each confirmed query can become a future example" — and "confirmed" names no confirming authority.** The same absence found in [Snowflake's VQR](../snowflake/260814_verified_query_repository.md). The question: who may promote a produced query into a reusable example, whether the machine is allowed to judge correctness or declare completion, and whether any bypass of a human review exists. → `docs/spec/suggestion.md`.

(4) **The memory layer is "derived, optional" — the system must remain correct with it switched off.** The framing is worth borrowing: an accumulated-context feature that the system cannot run without has quietly become canonical. The question: which regenerable stores are framed as evictable caches, and whether that discipline is applied to the retriever index as well as to the data substrate. → `docs/spec/data_layer.md`, `docs/spec/semantic_layer_retrieval.md`.

(5) **sqlglot plus a CTE rewriter is the SQL-planning substrate.** The question: whether SQL manipulation — reference extraction, compile gating, substitution, cascade impact, position resolution — is done in the same library, in which case Wren's transformation code is a readable reference implementation for the same class of problems. → `docs/spec/semantic_layer.md`.

(6) **Agent Skills — "they do not hide the primitives; they help the agent use them in the right order."** A workflow layer that declines to become a second, competing execution model. The question: where topology lives (code or configuration), and what is left per-node configurable. → `docs/spec/agent.md`.
