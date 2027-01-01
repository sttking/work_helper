# Conversational Analytics in Looker overview

## Overview
- **Vendor**: Google Cloud (Looker)
- **Product**: Looker + Gemini for Google Cloud
- **Subsystem**: conversational-analytics
- **Doc URL**: https://docs.cloud.google.com/looker/docs/conversational-analytics-overview
- **Captured at**: 2026-08-14
- **Topics**: Conversational Analytics, Gemini in Looker, NL-to-Looker-query, LookML grounding, data agents, custom instructions, verified queries, agent limitations, hallucination caveat

## Summary
Looker's natural-language surface, and the corpus's **purest composer**: it does not generate SQL. The assistant determines which fields, filters, sorts and limits a question needs, and then "Looker composes and executes the query by using the underlying LookML model" — the same path a human clicking through an Explore takes. Grounding comes from LookML metadata (`name`, `label`, `description`, `type`, `dimension_group`), and the claim attached to it is a governance claim rather than an accuracy one: all queries "adhere to the join logic, filtering, aggregation, and data permissions that are defined in your LookML model." Agents accept custom instructions (business glossaries, personas) and verified queries. The page still carries the standard Gemini caveat about plausible-but-wrong output.

> 🔴 **Scope correction, 2026-08-21 — this document describes the *Looker binding*, not the vendor.** Google's [Conversational Analytics API](../google/260821_conversational_analytics_api_overview.md) is the same product family reached at `geminidataanalytics.googleapis.com`, and against BigQuery, AlloyDB, Cloud SQL and Spanner it **generates and executes SQL**. The FAQ states both bindings in one sentence: *"the underlying generated query (SQL or Looker query) is expected to be deterministic."* Everything below remains accurate about Looker; nothing below is evidence about Google. `captured_at` is unmoved — the Looker page was not re-fetched.

## Snapshot context
The AI layer over [LookML](260814_lookml_terms_and_concepts.md), captured alongside it because the modeling doc alone does not reveal that Looker's assistant never emits SQL — the architectural fact that makes Looker the far end of this batch's spectrum. Compare [ThoughtSpot's Spotter](../thoughtspot/260814_spotter_semantic_layer.md), the batch's other explicitly non-text-to-SQL system.

## Key Insights

### ⭐ It emits a Looker query, not SQL
Conversational Analytics does not generate SQL directly. It determines the fields, filters, sorts and limits, and then "Looker then composes and executes the query by using the underlying LookML model." The LLM's output is a *field selection*, and everything downstream — join logic, aggregation, SQL dialect — is the existing LookML compiler's job.

This is the composer architecture at its most complete. The model never touches SQL syntax at all, so the entire class of syntactic and dialect errors is structurally absent, and so is any question that cannot be phrased as a selection over modeled fields.

### Grounding is ordinary metadata
The system uses "LookML parameters such as `name`, `label`, `description`, `type`, and `dimension_group`" to map a question to the right fields. Nothing exotic — the accuracy story rests on descriptions an analyst already wrote for the BI tool.

### The claim is governance, not correctness
> all queries "adhere to the join logic, filtering, aggregation, and data permissions that are defined in your LookML model"

Because the query is composed by Looker rather than written by the model, permissions and join semantics cannot be bypassed by a cleverly-worded question. That is a genuinely different guarantee from "the generated SQL is usually right."

### Agent context — instructions and verified queries
Data agents accept custom instructions: business glossaries, persona framing, and **verified queries** (noted as a limited preview feature). Instructions let an agent "map 'new business' to a measure that calculates monthly recurring revenue" — i.e. bridge business jargon to a modeled field.

### Stated limitations
- Agents cannot query verified queries "that contain pivots or custom fields."
- Filtering requires "exact matches of values in the underlying data or more advanced filter expressions such as wildcards."
- Dashboard agents do not support Advanced Analytics or custom instructions for LookML dashboards.

### The caveat survives the composer
> "Gemini for Google Cloud products can generate output that seems plausible but is factually incorrect. We recommend that you validate all output."

Worth noting on a system that cannot emit malformed SQL: removing the SQL-generation step removes syntax errors, not wrong answers. Choosing the wrong field is still available.

## Practical Takeaways
- "The model picks fields, the compiler writes SQL" is the cleanest statement of the composer bet — and it makes the ceiling explicit, since the answerable set is exactly what the model can express.
- Grounding on `label`/`description` means the NL surface inherits whatever description quality the BI layer already had; it is a redeployment of existing metadata, not a new authoring burden.
- Requiring exact value matches for filters is the value-linking problem surfacing again, unsolved, in a system that has removed every other source of error.
- A hallucination disclaimer on a deterministic-execution system is the honest position: constraining *how* a query is built does not constrain *which* query is chosen.

## Related Posts
- [Spotter AI context (ThoughtSpot)](../thoughtspot/260814_spotter_ai_context.md)
- [Cortex Analyst overview (Snowflake)](../snowflake/260814_cortex_analyst_overview.md)

## Competitive read

Five vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor — **and the lineage is LookML, not Google; see the correction under (1).**

(1) **⭐ A second standing composer, from a different lineage.** [competitors/AGENTS.md](../AGENTS.md) records ThoughtSpot as the standing external test of the position cited at `docs/research/competitors/COMPARISONS.md`. Looker is a second composer, arrived at independently and years earlier: the model selects fields, the LookML compiler emits SQL. The composer is therefore not one company's contrarian position but the default of the BI-native world, and a raw-SQL agent is the deviation from it. The question this decides: whether the inversion from composer to raw-SQL agent rests on a controlled comparison or on a failure-type argument, and where the burden of proof therefore sits. → `docs/research/competitors/COMPARISONS.md`, `docs/spec/nl2sql_runtime.md`.

> 🔴 **Corrected 2026-08-21 by the [google capture](../google/260821_conversational_analytics_api_overview.md).** "Two vendors, two lineages" does not survive: the second lineage is **LookML, not Google**. The same vendor, through the same API and the same model, writes raw SQL against every source that is not a modeled BI layer — so the two standing composers are ThoughtSpot and *the Looker binding*, and Google for BigQuery is a raw-SQL generator. What still stands is the substance: the composer remains the BI-native default. What does not stand is the vendor count. The sharpened rule is **binding follows from whether a semantic runtime already stands between the agent and the data** — which is why Looker composes and BigQuery does not, inside one company.

(2) **The refutation and the concession are in the same document.** The refutation of composer-triumphalism: Looker still ships "can generate output that seems plausible but is factually incorrect… validate all output." Deleting SQL generation deletes syntax errors and leaves field-selection errors untouched, so the composer's determinism buys less than it sounds. The concession: the governance guarantee is real and structural — because queries are composed rather than written, permissions and join semantics *cannot* be bypassed by a cleverly-worded question. The question: whether governance is enforced structurally (the forbidden shape can never be written) or as a checkpoint applied to SQL already written, and what each form costs and buys. → `docs/spec/access_shaping.md`, `docs/spec/nl2sql_runtime.md`.

(3) **⭐ The value-linking problem survives the composer.** Looker's stated limitation is that filtering "requires exact matches of values in the underlying data or more advanced filter expressions such as wildcards": the user says a natural-language value, the database stores a code, and a system that has otherwise eliminated SQL generation entirely still asks the user to type the stored value. The composer removes the query-construction error class but has no purchase at all on the question→data-values gap, which is a *retrieval* problem living upstream of query construction — so any argument that the composer subsumes what a retrieval layer does is answered here. The question: how a spoken value is bridged to the stored code — by the user, or by similarity search on the way in and result labeling on the way out. → `docs/spec/code_mapping.md`.

(4) **Verified queries make three.** Looker's verified queries (limited preview) join [Snowflake's verified query repository](../snowflake/260814_verified_query_repository.md) and [dbt's saved queries](../dbt/260814_mcp_server_tools.md): three vendors ship curated `(question, query)` pairs for *runtime reuse*. The question: whether a curated gold set serves answers at runtime, or only evaluation and retriever tuning — a different purpose from the same material. `Q?: should curated gold SQL also serve answers at runtime?` → `docs/spec/suggestion.md`.

(5) **Custom instructions are scoped per agent, per audience.** Looker's agents take business glossaries and persona framing — "map 'new business' to a measure that calculates monthly recurring revenue" — attached to the agent rather than to the person asking. The question: on which axes a registered instruction is scoped — per agent or audience, per person, per kind — and whether shared per-team context is a populated axis or an empty one. → `docs/spec/agent_custom_context.md`.
