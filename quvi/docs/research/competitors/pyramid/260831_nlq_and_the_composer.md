# Natural Language Query — the composer, with the LLM outside the query path

## Overview
- **Vendor**: Pyramid Analytics
- **Product**: Pyramid Decision Intelligence Platform (Discover / GenBI)
- **Subsystem**: nlq
- **Doc URL**: https://help.pyramidanalytics.com/Content/Root/MainClient/apps/Discover/NLQ/Natural_Language_Query.htm
- **Captured at**: 2026-08-31
- **Topics**: NLQ, GenBI, drop zones, hierarchies/measures/elements, MDX, SQL, LLM Engine, visualization selection

## Summary
Pyramid's NLQ does not generate a query. It resolves a question into **catalog members** and places them into the UI's own query builder: *"Pyramid interprets the questions and automatically finds the relevant hierarchies, measures, and elements, places them into the appropriate drop zones and selects the optimal visualization for the query."* The model's output is a **field selection**, and the platform composes and executes from there. Two consequences the doc states plainly: NLQ *"operates directly on **ANY supported database** (both SQL and MDX)"*, and *"Creating the response makes use of an LLM Engine, selected by your administrator."*

## Snapshot context
Captured in the 2026-08-31 vendor sweep, as one of two candidates surviving a check of eight enterprise BI incumbents. Read with [deployment options](260831_deployment_options.md) and [LLM integration](260831_llm_integration_and_plm.md) — the three together answer one question: *can an analytics agent from this vendor run inside a segregated estate, and what does it emit when it does.*

## Key Insights

### The drop zone is the interface, and it is the whole architectural claim
A "drop zone" is a slot in Pyramid's existing query builder — rows, columns, filters, measures. Saying the LLM fills drop zones is saying **the LLM's output space is the set of modeled members**, not a language. It cannot emit a predicate the builder cannot express, cannot write a CTE, and cannot name a column that is not in the model. That is the same containment ThoughtSpot and Looker reach by different routes, and it is reached here **without a proprietary query language being exposed to anyone** — the user sees a chart, the admin sees a model.

### Composing over MDX is the part no other captured vendor does
*"ANY supported database (both SQL and MDX)"* is a wider composition target than the rest of the composer family, which compose over SQL sources or over their own model. Multidimensional sources (Analysis Services and kin) are exactly the estates where a raw-SQL agent has the least purchase, and they are common in the same on-premise installed base this directory is interested in. The composer's cost — expressiveness ceiling — is paid once and buys two query languages.

### The LLM is a component the administrator chooses, not a service the product is
*"an LLM Engine, selected by your administrator"* places model choice at the deployment, which is the precondition for the off-grid story examined in [LLM integration](260831_llm_integration_and_plm.md). Note what this doc does **not** say: nothing here describes what is transmitted to that engine. Third-party coverage describes a metadata-only prompt returning a "recipe" the platform then executes; **that phrasing appears in no Pyramid page retrieved for this capture**, and no read here leans on it.

## Practical Takeaways
- A composer does not need its own query language. Pyramid's model output is *builder state*, which is a narrower and more auditable surface than an IR — nobody has to learn it because nobody reads it.
- "Which languages can the composer target" is a better competitive question than "does it compose", and MDX is the answer that separates this one.
- When a vendor doc says an admin picks the LLM, the interesting question is not quality but **location** — it is the hook every air-gap claim hangs on.

## Related Posts
- [Spotter semantic layer (ThoughtSpot)](../thoughtspot/260814_spotter_semantic_layer.md)
- [Conversational analytics overview (Looker)](../looker/260814_conversational_analytics_overview.md)

## Competitive read

Four vendor positions, each with the section that holds the other side. Nothing about that side is stated here; it is read at the anchor.

(1) **The composer count is now four, across four lineages.** ThoughtSpot, Looker, GoodData and now Pyramid all place a system-owned composer between the model and the query: the model's output is a field selection, and the platform composes and executes. This directory has already recorded that the composer is the BI-native default; Pyramid does not change the conclusion, it raises the count and adds the lineage where the default is most defensible — see (2). The question this decides: whether the agent writes the target dialect directly from a curated catalog, or fills a composer the system owns. → `README.md`.

(2) **⭐ The MDX leg is a capability the composer buys by owning its runtime, and better SQL does not reach it.** Pyramid's builder is an owned runtime, and owning it is what lets one NLQ surface address SQL and multidimensional sources alike. In an estate whose reporting sits on cubes, a raw-SQL premise is not a better answer to the same question — it is an answer to a different question. **A boundary to state rather than a defect to fix.** The questions: whether an agent that does not own the runtime its grammar targets can carry a second query language at all, and how far the segregated on-premise estates described at `README.md` overlap with the estates that still run MDX — more, on the installed-base evidence here, than the cloud-vendor set would suggest. → `docs/spec/nl2sql_runtime.md`, `docs/spec/db_connection.md`.

(3) **The LLM is a swappable deployment-time component, and what the swap protects is data distance.** The LLM Manager makes the model a component the administrator chooses, not a service the product is, and what Pyramid protects by it is the ability to keep data away from the model. The question: what a customer-chosen model is protecting — the ability to run at all in a disconnected estate, or the ability to keep data away from the model. Those are different threats, and a customer in a segregated estate has both. → `README.md`.

(4) _DEFER — the subject is visualization selection ("selects the optimal visualization"), which no product-architecture section covers; the nearest section by subject is `docs/spec/report.md`._
