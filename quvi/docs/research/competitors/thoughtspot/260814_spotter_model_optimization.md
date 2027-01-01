# Optimize your data model

## Overview
- **Vendor**: ThoughtSpot
- **Product**: ThoughtSpot Cloud
- **Subsystem**: spotter-model
- **Doc URL**: https://docs.thoughtspot.com/cloud/26.8.0.cl/spotter-model
- **Captured at**: 2026-08-14
- **Topics**: Model curation, column naming, synonyms, descriptions, indexing, high cardinality, Column Sets, data type mismatch, PII, wide vs long tables

## Summary
The curator's checklist for making a ThoughtSpot **Model** work with Spotter. It is the most numerically specific curation doc in this batch: keep a Model under **50 columns**, keep column descriptions under **400 characters** (Spotter reads no further) and ideally around **200**, keep date columns under two, and enable **indexing** on the columns whose *values* users will name. Its anti-pattern list reaches past metadata into physical modelling — long/narrow metric-value tables should be flattened so "each distinct business metric becomes its own column."

## Snapshot context
Where [Semantic layer](260814_spotter_semantic_layer.md) states that queries are generated deterministically from a governed model, this page is what the curator must do to that model first — and [AI Context](260814_spotter_ai_context.md) is the instruction layer added on top of it.

## Key Insights

### Numbers
| Item | Value |
|---|---|
| Recommended maximum Model size | **50 columns** |
| Column description length Spotter considers | **400 characters** |
| Recommended description length | **~200 characters** |
| Date columns | keep to **fewer than two** where possible |

### What a curator configures
Column names · column descriptions · synonyms · column availability/visibility (which columns appear vs. stay hidden) · indexing configuration · Model-level formulas · **Column Sets** (groupings for high-cardinality optimization) · data types (attribute vs. measure, date vs. text) · default aggregation granularity (via TML properties such as `default_date_bucket`).

### Indexing — the value-matching mechanism
- **"Indexing is essential for enabling access to relevant data values and accurately identifying specific column values in queries."**
- Indexing is what lets Spotter recognize that a user's spoken value corresponds to a stored one.
- **Always disable indexing for PII.**
- Do not index descriptive free-text columns, or unused columns with overlapping values.

### Descriptions are written for humans, and read by the AI
- **"Column descriptions are written for end users. They answer questions about what the data represents."**
- **"Spotter uses column descriptions to understand basic column meaning when AI Context is absent."** — the human-facing field is the AI's fallback.
- "Keep descriptions concise (maximum 400 characters). Spotter considers up to 400 characters, but aim for around 200 characters for optimal AI Context generation."

### Naming constraints (unusually explicit)
Avoid identical strings across columns · avoid abbreviations and domain jargon · no leading digits · no special characters (except `%` where necessary) · avoid overlap with ThoughtSpot search keywords · use spaces as delimiters, not brackets or emojis · avoid similar or overlapping column names.

### Physical-modelling demands
- **"The recommended approach is to flatten the table so that each distinct business metric becomes its own column."** — long/narrow metric-value shapes are an anti-pattern.
- Fix column *type* mismatches (a "weeks" column typed as text attribute rather than numeric).
- Fix column *value* mismatches (date text stored in a text column).
- Use formulas or Column Sets for high-cardinality columns.

### Readiness
There is no numeric readiness score. An "Optimize for Spotter readiness" guidance message appears when recommended steps remain.

## Practical Takeaways
- A 50-column ceiling and a two-date-column guideline are strong signals that context is being spent linearly on schema width, with curation as the only lever.
- A hard 400-character truncation on descriptions is a silent failure mode: a longer description is not rejected, it is simply not read past the cap.
- Indexing values (not just naming columns) is what makes user-spoken values resolvable — and it collides directly with PII handling, which is why the PII exception is stated as absolute.
- Requiring wide tables pushes real ETL work onto the customer before the assistant performs.

## Related Posts
- [AI Context](260814_spotter_ai_context.md)
- [Semantic layer](260814_spotter_semantic_layer.md)
- [Curate an effective Genie Agent](../databricks/260814_genie_curation_best_practices.md)

## Competitive read

Five vendor positions, each with the section that holds the other side; nothing about the other side is stated here.

(1) **Value indexing resolves a spoken value to a stored one — with no stated disclosure.** "Accurately identifying specific column values in queries" is done by an index of actual values, and the page says nothing about what the asker is shown when a value has been substituted, nor about a guard for a literal that was already a valid stored code. The question: how a value substitution is disclosed to the asker — original wording, interpreted value, rival candidates, and whether a similarity score is shown at all, given that a wrong match still yields plausible-looking numbers — and what stops a conversion from natural language into codes from becoming a conversion from codes into other codes. → `docs/spec/code_mapping.md`.

(2) **The 50-column ceiling.** ThoughtSpot's answer to schema width is a recommended cap plus curation (hide the columns that confuse). Third vendor in this batch to solve width by asking the customer to shrink. The question: whether column width is handled by a recommended number, by operators hiding columns, or by retrieval — and whether *table* count and *column* count get the same answer, given that a column the agent cannot see cannot appear in its SQL. → `docs/spec/semantic_layer_retrieval.md`.

(3) **⚠️ The 400-character truncation.** "Spotter considers up to 400 characters" — a longer description is not rejected, it is silently half-read. The general failure mode: an unstated cap on prompt-borne text is a read-time truncation waiting to happen, and a cap enforced at registration fails loudly where one enforced at read time fails silently. `Q?: is there a length bound on catalog element/model/expression descriptions, and if one is ever needed, is it enforced at registration rather than by truncation at read time?` → `docs/spec/semantic_layer_retrieval.md`, `docs/spec/agent_custom_context.md`.

(4) **"Descriptions are written for end users… Spotter uses them when AI Context is absent."** ThoughtSpot separates a human-facing description from an agent-facing instruction (see [AI Context](260814_spotter_ai_context.md)), with the human field as fallback. Two fields cannot serve two readers with one text, but they can diverge from each other. The question: whether a catalog element carries one text read by both people and the agent, or two texts in two registers — and, if two, what keeps them from diverging. → `docs/spec/semantic_layer.md`.

(5) **Flatten-your-tables is the same customer-side remodelling tax** Databricks charges via prejoining ([Curate an effective Genie Agent](../databricks/260814_genie_curation_best_practices.md)). The question: whether the agent must be handed a reshaped table before it performs, or writes SQL against whatever physical shape exists. → `docs/research/competitors/COMPARISONS.md`, `docs/spec/data_layer.md`.
