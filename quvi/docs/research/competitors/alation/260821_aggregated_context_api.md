# Alation Aggregated Context API — catalog retrieval as the agent's only ground

## Overview
- **Vendor**: Alation
- **Product**: Alation Cloud Service (Aggregated Context API, GA at backend 2025.1.5)
- **Subsystem**: retrieval
- **Doc URL**: https://developer.alation.com/dev/docs/guide-to-aggregated-context-api-beta — with https://developer.alation.com/dev/reference/getaggregatedcontext
- **Captured at**: 2026-08-21
- **Topics**: aggregated context, signature, search mode, bulk mode, popularity ranking, metadata-only response, top-50 columns, catalog retrieval, Cloud-only availability

## Summary
**This is the API the whole Alation agent story stands on, and it returns metadata only — never SQL.** *"The API takes a natural language question (for example: What certified data assets are used to determine customer retention?), searches the catalog to identify the most relevant data assets, and then structures the response for use by an AI application or agent."* The generation step is the caller's; Alation's contract is to hand back the right slice of catalog.

Two modes. **`search`** (default) takes the natural-language question and ranks; a signature is *"recommended, but optional."* **`bulk`** is direct retrieval of named objects — *"The signature object is mandatory and precisely defines the objects to be retrieved. The Documentation object type is not supported in `bulk` mode."* The **signature** is the field-selection contract: it declares *"Required fields that must be included in the response"* and *"Optional fields that may be included in addition to the required fields (only applies to `search` mode)."*

Object types returned span schemas, tables, columns, documentation, queries, glossary/article/term, and BI folders, reports and report fields — **the catalog's whole vocabulary, including BI assets and past queries**, not just the physical schema.

The response is capped, and the caps are the interesting part: **"Top 50 columns by popularity"**, **"Top 5 by popularity"** for common joins and common filters, and BI fields *"a maximum of 100 per BI report, selected randomly."*

**Availability caveat**: the guide states the API is *"available on Alation Cloud Service instances"* and generally available as of backend version 2025.1.5.

## Snapshot context
Captured as the first of three Alation documents because it is the only one that is *product documentation* rather than a launch announcement, and because everything the vendor claims about agent accuracy reduces to what this endpoint returns. Selected to test `docs/spec/semantic_layer_retrieval.md` and its scale-tiering, and `docs/spec/nl2sql_runtime.md`.

Alation entered this directory on 2026-08-21 after a competitor sweep found it entirely absent from the archive despite being, structurally, the closest external match to the grounding-substrate position cited at `docs/spec/semantic_layer.md` — and despite having absorbed **Numbers Station** (acquired 2025-05-20), whose 2024 blog the archive already holds at [nl2sql/240226](../../nl2sql/240226_blog_numbers_station_key_making_text_to_sql_work.md).

## Key Insights

### The selection criterion is popularity, and that is a real architectural choice
Alation's criterion is **usage frequency** — top 50 columns by popularity, top 5 joins and filters by popularity — which is only available to a vendor that has been ingesting the customer's query logs for years. It has one property no eval-tuned selector can claim: it needs no gold set to bootstrap, because the organization's own query history *is* the prior. The question this decides: what ranks catalog objects into the prompt when the catalog is too big, and whether that ranking is measured. → `docs/spec/semantic_layer_retrieval.md`.

Its weakness is the mirror image: popularity is a prior about what people asked before, and it cannot surface the column nobody has queried yet. **Popularity is self-reinforcing and unmeasured** — nothing in the guide says what recall the top-50 cut achieves.

### `bulk` mode is the agent-facing half, and it inverts who chooses
In `search` the API ranks; in `bulk` the caller names the objects and the signature is mandatory. A capable agent therefore does two passes — discover, then fetch precisely — arrived at as two API modes. Whether the same two passes appear as two tools: → `docs/spec/nl2sql_runtime.md`.

### The corpus includes queries and BI assets
`Query`, `BI Report`, `BI Field` and `Glossary/Term` are first-class returnable objects. The agent is grounded not only in schema-plus-description but in **what has already been built on top of the schema**. This is the asset-reuse position recorded for Databricks Genie at `docs/research/competitors/COMPARISONS.md`, present here in the retrieval contract itself.

> 🔁 **Qualified by the repo clone the same day.** This API's response vocabulary is schemas/tables/columns — the catalog's physical shape, offered to any caller's agent. But **Alation's own agents are not bound to it**: both query agents in the [AI Agent SDK](260821_ai_agent_sdk.md) address **data products**, and `sql_query_agent` refuses to run without a `data_product_id`. So the ranking analysis below describes the *substrate Alation sells to other people's agents*, not necessarily the path its own agents take. Two grounding units coexist; do not generalize from this one to the product.

### Cloud-gated, and that matters for where the vendor is met
The agent-facing API is documented for **Alation Cloud Service**. Alation does sell customer-managed (on-premises) deployment, but its own documentation says *"Alation Cloud Service offers a broader and more versatile set of features and is the recommended deployment option."* **The catalog is deployable on-prem; the agent surface is documented on Cloud.** This is the [open-core scope trap](../wrenai/260820_open_core_boundary.md) in a different packaging — same discipline, different boundary — and it is a correction to the initial read that put Alation in the on-prem column without qualification.

## Practical Takeaways
- Ask any catalog-grounded competitor what its **selection criterion** is. Popularity, certification and eval-tuned recall are three different products wearing the same interface.
- A hard cap ("top 50 columns") with no published recall figure is an unmeasured truncation. It is the same silent-cap failure mode this repo flags in its own workflows.
- Query-log ingestion is a moat you cannot buy late. It is the input Alation's ranking runs on, and a new entrant does not have it on day one.

## Related Posts
- [AI Agent SDK — the tool and agent surface](260821_ai_agent_sdk.md)
- [Agent Builder and AIOS](260821_agent_builder_aios.md)

## Competitive read

**(1) ⭐ A curated, description-rich catalog is the agent's ground — and what gets cut when it is too big is decided by an unpublished popularity ranking.** The physical DDL is not enough; the catalog is. When the catalog exceeds the response caps, Alation cuts by popularity and publishes no measurement of what the cut costs. The question this decides: what the agent stands on, and — when it cannot stand on all of it — whether the cut is measured or assumed. `Q?: how does a usage-frequency baseline score on recall@K over gold SQL, against a selector that is measured on the same harness?` If usage-frequency ranking matches or beats an LLM selector on recall, a large part of a selector's cost is unjustified — a cheap, decisive experiment, and the most actionable item in the Alation capture. → `docs/spec/semantic_layer.md`, `docs/spec/semantic_layer_retrieval.md`.

**(2) Retrieval reaches queries, BI reports, BI fields and glossary terms in one call.** The agent can be handed "the dashboard that already answers this" as grounding, from the same endpoint that hands it tables. The gap this directory noted at three vendors (verified/saved queries as *runtime* reuse) now appears at a fourth, in the retrieval layer rather than as a saved-query feature. The question: whether previously built artifacts — saved queries, reports — are a grounding object beside the schema, a separate substrate with its own consumer surface, or not posed at all. → `docs/spec/semantic_layer.md`.

**(3) The caps are silent truncations.** *"Selected randomly"* for BI fields and an unexplained top-50 for columns, with no published recall figure. A competitor that truncates without a published recall number is making a claim it cannot defend, and *"even when a generated SQL query executes successfully, that doesn't guarantee it's delivering the right answer"* (Alation's own words, [in the structured-data write-up](260821_agent_builder_aios.md)) is precisely the failure this produces. The question: whether exposure is cut by a fixed cap or tiered by domain scale, and whether what the tier costs is measured. → `docs/spec/semantic_layer_retrieval.md`.

**(4) The deployment read is corrected, in the competitor's favour and then partly back.** Alation genuinely ships customer-managed on-prem, as Denodo and Wren Enterprise Plus do. But the *agent* API is documented Cloud-only, and the vendor steers to Cloud. In a network-segregated account the Alation that is met is the catalog, and whether the agent layer comes with it is an open question, not a settled one. **Do not argue this from the docs alone** — it is a packaging question, and packaging questions are answered by asking, not by reading. The question: whether the agent surface can be deployed inside the customer's network at all. → `README.md`.

🔁 **Answered 2026-08-21, and the answer is stronger than "open question" — the concession is withdrawn.** Chased on the user's question (*"is Alation really not air-gap capable?"*) after the same check reversed the Wren leg the same day.

- **The vendor's own comparison page puts the agent surface on the Cloud side of the line.** [Alation Cloud Service vs. Customer-Managed](https://docs.alation.com/en/latest/welcome/CloudAndOnPrem/index.html) lists **"Alation Agent" as Cloud only**, along with *ALLIE AI Suggested Descriptions*, *Intelligent Search* and the *New User Experience*, and states *"Alation Cloud Service offers a broader and more versatile set of features and is the recommended deployment option."* **Customer-managed Alation is the catalog without the AI.**
- **⭐ BYO LLM is not merely undocumented — it is refused in writing.** ALLIE AI runs on **Amazon Bedrock**, and the [feature's own doc](https://docs.alation.com/en/latest/steward/AISuggestedDescriptions/AISuggestedDescriptions.html) answers the question directly: *"Alation doesn't currently provide the capability for customers to use their own LLM in conjunction with Alation's prompts. Alation's prompts have been carefully crafted to work specifically with the LLM [Alation uses]."* A hosted-model dependency stated as a design commitment cannot be satisfied inside a segregated network.
- **The word "air-gapped" appears nowhere in Alation's material.** Unlike Wren, there is not even a pricing bullet to lean on.
- **One counter-signal, deliberately not adopted.** The [AIOS page](https://www.alation.com/aios/) (2026-07) says *"GPT, Claude, open source, or custom. You can use any model, yes even your own."* — in direct tension with the ALLIE AI doc. AIOS is the newer layer and **Agent Builder is private beta**, so this may be a real change rather than a contradiction. It is marketing copy against product documentation, which is the exact shape that misled the Wren air-gap read, so the docs win until a product page says otherwise.
- **What this means for the comparison.** Of the three vendors re-checked that day, Denodo is the only one whose agent layer is documented as deployable inside the customer's network; against Alation the on-prem contrast **holds** — in a segregated account their agent layer does not arrive. **Watch condition** — the read reverses the moment AIOS/Agent Builder documents customer-managed deployment *with* a self-hosted model path. → `README.md`.
