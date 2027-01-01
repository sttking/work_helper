# AI Context

## Overview
- **Vendor**: ThoughtSpot
- **Product**: ThoughtSpot Cloud
- **Subsystem**: ai-context
- **Doc URL**: https://docs.thoughtspot.com/cloud/26.8.0.cl/spotter-ai-context
- **Captured at**: 2026-08-14
- **Topics**: AI Context, agent-facing instructions, auto-generation, destructive regeneration, column disambiguation, default filters, 400-character cap, indexing prerequisite

## Summary
AI Context is ThoughtSpot's **agent-facing instruction layer**, attached at the data-model column level and deliberately distinct from a human-facing column description: its purpose "is to provide the Spotter AI with clear, permanent, and reusable instructions," written "as a clear command for the AI." It is **auto-generated first and human-edited after** — and the page states a hazard worth carrying: **regenerating rewrites all existing AI Context, including manual edits.**

## Snapshot context
The instruction layer sitting on top of the Model curated in [Optimize your data model](260814_spotter_model_optimization.md), and the structured representation that [Semantic layer](260814_spotter_semantic_layer.md) says Spotter consults alongside metric definitions and join logic.

## Key Insights

### What it is, and how it differs from a description
- Attaches at the **data model column level**, and does **not** sync down to the underlying physical tables.
- **"Its purpose is to provide the Spotter AI with clear, permanent, and reusable instructions."**
- **"It provides a foundational understanding that helps Spotter choose the correct columns and values for _all_ queries on that data model"** — as opposed to natural-language context inside a single question, which is one-off coaching.
- Where a description documents *what data exists*, AI Context instructs *how to interpret it*.

### What belongs — and what does not
**Belongs**: column disambiguation and prioritization rules · default filtering logic and business rules · interpretation guidance for non-standard formats, abbreviations and date formats · direct instructional commands.

**Does not belong**: descriptive notes meant for human readers · verbose documentation · anything past 400 characters.

- **"Be direct and instructional… write context as a clear command for the AI."**

### Authored by both, and the regeneration hazard
- The system **auto-generates** initial context; users then review, edit and refine it.
- **"Regenerating AI Context rewrites all existing AI Context, including your manual edits."**
- **"Coaching is an iterative process."** — "After adding or editing context, ask Spotter a few test questions to see how its behavior has changed."

### Numbers
| Item | Value |
|---|---|
| Maximum length | **400 characters** |
| Optimal auto-generation range | 150–250 characters |
| Recommended manual length | ~200 characters |
| Index build time | 5–10 minutes |

### Prerequisites
- Requires edit access to the data model.
- Quality depends on descriptive column names, clear descriptions, and **indexed values**: "Enabling indexing on attribute columns provides the AI with visibility into the actual values." Indexing should be enabled *before* generation for best results.

## Practical Takeaways
- Separating an agent-facing instruction field from a human-facing description is a real design position: two readers, two texts, two registers.
- Generate-then-edit is a sensible way past the blank-page problem — but only if regeneration is surgical. Here it is not, and the doc says so.
- A 400-character instruction budget per column forces prioritization, and makes "which column needed instructing" a curation decision rather than a documentation exercise.
- Value indexing is a prerequisite for good instruction generation, which couples the governance decision (index or not, especially for PII) to answer quality.

## Related Posts
- [Optimize your data model](260814_spotter_model_optimization.md)
- [Semantic layer](260814_spotter_semantic_layer.md)
- [Curate an effective Genie Agent](../databricks/260814_genie_curation_best_practices.md)

## Competitive read

⭐ **This page documents wholesale regeneration of human-edited content as the supported path.** Four vendor positions, each with the section that holds the other side; nothing about the other side is stated here.

(1) **"Regenerating rewrites all existing AI Context, including your manual edits" — destructive regeneration, shipped.** Generate-then-edit is the authoring model, and the regenerate action is not surgical: it replaces the whole field, manual edits included. The rule this tests: *machine-authored content that a human may edit must never be regenerated wholesale* — and its sibling, that an operation by someone who never touched a field must not be able to wipe another person's manual values in it. The question: whether a refresh of machine-authored text is a surgical edit against the existing body or a wholesale regeneration, and whether any lifecycle operation (a merge, a re-sync) can erase a human's edits as a side effect. → `docs/spec/code_mapping.md`.

(2) **Two fields, two registers, the human one as fallback.** Descriptions are "written for end users," AI Context is "written as a clear command for the AI," and Spotter reads the description only when the AI Context is absent. One field cannot drift against itself; two fields let each reader get its own register. `Q?: should a catalog element carry an agent-facing instruction distinct from its human-facing description, and if so what stops the two from diverging?` → `docs/spec/semantic_layer.md`, `docs/spec/agent_custom_context.md`.

(3) **Generate first, then have a person refine.** The system auto-generates initial context and users review and edit it — the pattern the [Metacrap](../../ontology/010826_Blog_Metacrap_Seven_Straw_Men_Of_The_Meta_Utopia.md) reading in this archive argues for, on the ground that neither a better editor nor an aligned incentive fixes blank-page laziness, so candidates should be generated and *approved* rather than authored from blank. What this page does not state is a promotion discipline: what makes an auto-generated draft count as accepted, and what a person's rejection of one is worth against the next regeneration. The question: what promotes an auto-generated label — a person's edit, or a proof that the label is safe — and whether a human's rejection can ever be resurrected by regeneration. → `docs/spec/column_label_gate.md`.

(4) **A 400-character cap on the agent-facing field, paired with the 400-character cap on descriptions** in [Optimize your data model](260814_spotter_model_optimization.md), means ThoughtSpot budgets roughly 800 characters of prose per column. A concrete calibration point for anyone reasoning about how much per-column text a catalog can afford. The question: how much per-element prose a catalog affords before it crowds the context the retriever exists to ration. → `docs/spec/semantic_layer_retrieval.md`.
