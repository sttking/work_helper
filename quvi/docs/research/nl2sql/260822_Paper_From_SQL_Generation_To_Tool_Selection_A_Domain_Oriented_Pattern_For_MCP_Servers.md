# From SQL Generation to Tool Selection: A Domain-Oriented Pattern for MCP Servers

**Source** arXiv preprint · 2026-08-22 · [original](https://arxiv.org/abs/2608.22063) · Bartolomeo Bogliolo (affiliation not listed on the arXiv abstract page)
**Difficulty** L1 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The three architectural invariants, the scoring rubric behind the "mean score", the seventeen task definitions, and the YAML/SQL declaration format of MCP Blueprint are reconstructed from the abstract and are **unverified**.

## Abstract

LLM agents increasingly reach enterprise data through the **Model Context Protocol**, and most MCP database servers maximize flexibility by exposing **a single generic SQL execution tool**. This paper proposes the **Domain-Oriented Tooling Pattern**: instead of generating SQL at query time, the model **selects from a small set of domain-aligned tools** whose parameterized queries encapsulate schema navigation, joins, and business rules **on the server side**. The pattern is formalized around **three architectural invariants** and introduces **Model Demotion** — the observation that replacing SQL synthesis with intent classification **lowers the model tier required** to serve routine requests. The reference implementation, **MCP Blueprint**, declares domain tools as YAML metadata plus external parameterized SQL files. A public reproducibility benchmark compares three MCP server designs — **raw SQL execution**, a **thin generic tool pack**, and a **verticalized domain pack** — on **four local models (3B–8B)** across **seventeen customer-facing tasks** over the **Sakila** database (609 completed cells; temperature 0; three repetitions per cell). The verticalized pack reaches a pooled mean score of **0.939** versus **0.666** for raw SQL and **0.605** for the generic pack; the **smallest model improves from 0.583 to 0.929**, matching or exceeding every larger configuration while cutting **cost per correct answer by an order of magnitude**. All harness code, prompts, gold answers, frozen packs and per-cell results are public.

## Progression
- **rival** [Inside Our In-House Data Agent](251001_Inside_Our_In_House_Data_Agent.md) · 251001 — opposite pole: raw SQL on rich metadata vs. verticalized tool selection
- **empirical_backup** [Deliver reliable AI with the dbt Semantic Layer and dbt MCP Server](../ontology/260205_blog_dbt_semantic_layer_mcp_server_reliable_ai.md) · 260205
- **see also** [Beyond the Harness: End-to-End Optimization of Context Artifacts for Enterprise Text-to-SQL](260824_Paper_Beyond_The_Harness_End_To_End_Optimization_Of_Context_Artifacts_For_Enterprise_Text_To_SQL.md) · 260824
