# Create and manage a Genie Agent

## Overview
- **Vendor**: Databricks
- **Product**: Databricks AI/BI
- **Subsystem**: genie-agents
- **Doc URL**: https://docs.databricks.com/aws/en/genie-agents/set-up
- **Captured at**: 2026-08-14
- **Topics**: Genie Agent configuration, 30-table limit, Unity Catalog, embedded compute credentials, row-level security, example SQL, SQL functions, cloning

## Summary
The configuration reference for a Genie Agent. It carries the numbers the rest of the Genie documentation assumes — **at most 30 tables or views per agent**, 10,000 conversations per agent, 10,000 messages per conversation — and two structural facts that matter more than the numbers: query execution uses **the agent author's embedded compute credentials** while data visibility is still resolved per end user through Unity Catalog, and **Genie is not confined to the tables attached to the agent.**

## Snapshot context
Where [Genie](260814_genie_overview.md) frames the three surfaces and [Curate an effective Genie Agent](260814_genie_curation_best_practices.md) gives the authoring method, this page is the contract: limits, permissions, and what the curated table set actually means.

## Key Insights

### Hard limits
| Item | Limit |
|---|---|
| Tables or views per agent | **30** |
| Conversations per agent | 10,000 |
| Messages per conversation | 10,000 |

### The curated table set is a default, not a boundary
> **"Genie can query tables beyond those explicitly added to an agent. Access is controlled by Unity Catalog permissions, not by the Genie Agent itself."**

Genie "uses the attached tables and views by default," but users may prompt for joins outside that set or edit the SQL directly. Curation steers; it does not confine.

### Two credential layers
- **"Your compute credentials are embedded into the Genie Agent and used to process all Genie queries for all users."** — the *warehouse* runs under the author's credentials.
- "Agent end users have their own data credentials applied on queries, so they only see data they are supposed to see." — *visibility* is still per user, enforced by Unity Catalog row-level security and column masks.
- End users additionally need SELECT on every data object, and CAN VIEW / CAN RUN on the agent.

### Configuration surfaces
- **Data objects** — Unity Catalog tables/views, added under Configure → Data.
- **Instructions** — general text guidance in an Instructions panel.
- **Example SQL queries** — added manually or accepted from query suggestions, fully editable afterwards, each associated with an author-written question.
- **SQL functions** — copied along when an agent is cloned.
- **Knowledge store** — referenced in configuration but not documented on this page.

### Requirements and operational notes
- Data must be registered to Unity Catalog; a **Pro or serverless** SQL warehouse is required (standard will not do); partner-powered AI features must be enabled account- or workspace-wide, by an account administrator.
- Cloning an agent copies its context but **excludes chat threads and Monitor tab data** — "useful when you want to test changes in a separate agent or reuse the original context in a new one."
- New agents are saved to the creator's user folder by default.

## Practical Takeaways
- A 30-table ceiling is a product-shaping constraint: it forces prejoining into views and pushes modelling work back onto the customer before the assistant is usable on a wide schema.
- "Curation steers but does not confine" is a deliberate accuracy/coverage trade — the assistant can rescue a question the curator did not anticipate, at the cost of the curated set being no guarantee of what gets queried.
- Author-embedded warehouse credentials plus per-user data credentials is a two-layer story that is easy to misread as "the agent runs as me."
- Clone-without-history is a cheap way to get a staging copy of a configuration.

## Related Posts
- [Genie](260814_genie_overview.md)
- [Curate an effective Genie Agent](260814_genie_curation_best_practices.md)
- [Cortex Analyst](../snowflake/260814_cortex_analyst_overview.md)

## Competitive read

Four vendor positions, each with the section that holds the other side; nothing about the other side is stated here.

(1) **⭐ Scale: a hard 30-table cap.** Databricks' answer to "the catalog is bigger than the context" is a ceiling plus an instruction to prejoin into views — remodelling pushed onto the customer before the product works on a wide schema. The question: who absorbs the gap between catalog size and context — the customer reshaping tables, or the product narrowing what the agent sees — and, if the product, by what measure the narrowing is tuned and whether a wrong-table miss gets a recovery stage that a cheaper miss does not. → `docs/spec/semantic_layer_retrieval.md`.

(2) **⭐ "Curation steers but does not confine."** Genie "can query tables beyond those explicitly added to an agent. Access is controlled by Unity Catalog permissions, not by the Genie Agent itself." Databricks buys coverage — a question the curator never anticipated can still be answered — and pays with a curated set that guarantees nothing about what actually gets queried, which makes the operator's hiding decision advisory. The question: whether the curated set is a boundary or a default — whether a column the operator has hidden can still appear in the SQL. → `docs/spec/semantic_layer_retrieval.md`, `docs/spec/semantic_layer.md`.

(3) **Credentials: the author's warehouse, the user's visibility.** Databricks embeds the author's compute credentials for execution while relying on Unity Catalog row-level security and column masks for per-user visibility — "users only see data they have permission to access" leans entirely on a substrate the vendor owns. The question: whether per-user visibility is inherited from a substrate the vendor controls or reconstructed by the product over a customer's permission system it does not own — and, if reconstructed, who holds the permission values, on which surfaces the shaping is applied, and who the statement runs as. → `docs/spec/access_shaping.md`, `docs/spec/sql_execution.md`.

(4) **Clone-without-history as the staging copy.** Cloning copies a configuration while excluding chat threads and Monitor data, "useful when you want to test changes in a separate agent" — and appears to be a one-way copy with no merge back. If so, a curator testing a change has no way to land just part of it. The question: whether an isolated copy of the catalog has a promotion path back, and whether part of a tested change can be landed while the rest is discarded. → `docs/spec/sl_version.md`.
