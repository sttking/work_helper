# Genie

## Overview
- **Vendor**: Databricks
- **Product**: Databricks AI/BI
- **Subsystem**: genie
- **Doc URL**: https://docs.databricks.com/aws/en/genie/
- **Captured at**: 2026-08-14
- **Topics**: Genie One, Genie Agents, Genie Code, Unity Catalog governance, role separation, verified answers, pricing

## Summary
The entry page for Databricks' natural-language data experience, which at capture is split into **three role-separated surfaces**: **Genie One** (the business user asks questions), **Genie Agents** (data teams configure trusted data, metrics, business rules and verified answers), and **Genie Code** (a developer/technical assistant). All answers are "grounded in your organization's data and governed through Unity Catalog." The page is largely positioning and billing; the mechanism lives in [Create and manage a Genie Agent](260814_genie_agent_setup.md) and [Curate an effective Genie Agent](260814_genie_curation_best_practices.md).

## Snapshot context
Databricks' equivalent of [Cortex Analyst](../snowflake/260814_cortex_analyst_overview.md) as a product entry point. Capture caught a rename mid-flight — what the ecosystem still widely calls "Genie spaces" is now "Genie Agents" (see read (2) against `docs/research/competitors/COMPARISONS.md`).

## Key Insights

### Three surfaces, split by role
| Surface | Audience | Job |
|---|---|---|
| **Genie One** | business users | "a single place to ask data questions in natural language, explore AI/BI dashboards, and run Databricks Apps" |
| **Genie Agents** | data teams / analysts | "domain-specific environments where data teams configure trusted data, metrics, and business rules that power responses in Genie One" |
| **Genie Code** | developers | technical assistant (billed separately) |

A question asked in Genie One is answered using the configuration established in a Genie Agent.

### What an analyst configures
Datasets, sample queries, instructions, metrics, business rules, and verified answers — the page frames these collectively as establishing "a trusted data environment," and says analysts "add metrics, business rules, and verified answers to improve Genie One response quality." It does not explain the mechanism by which each influences generation.

### Governance is the framing
"Every answer is grounded in your organization's data and governed through Unity Catalog." Unity Catalog is presented as the single governance substrate rather than a per-product permission model.

### Commercial state at capture
- "Genie One and Genie Agents usage by users is free through January 31, 2027."
- Service principals are excluded from that promotion and are billed.
- Genie Code's billing model changed on 2026-07-08.
- "Account admins can manage budgets and cost controls for Genie."

### What the page does not say
No statement of whether Genie generates or executes SQL, no context or table limits, and **no accuracy or hallucination caveat of any kind**.

## Practical Takeaways
- Splitting the product by role — consumer surface, curator surface, developer surface — rather than shipping one interface with permissions is a legible product decomposition.
- Free-through-January-2027 pricing signals a land-grab phase; capability comparisons drawn now should not assume the economics hold.
- A product entry page with no accuracy caveat is a marketing choice, not evidence of accuracy; the caveats do exist, in the curation doc.

## Related Posts
- [Create and manage a Genie Agent](260814_genie_agent_setup.md)
- [Curate an effective Genie Agent](260814_genie_curation_best_practices.md)
- [Cortex Analyst](../snowflake/260814_cortex_analyst_overview.md)

## Competitive read

A thin page, so a short read — but the role split is a real datapoint and the naming change needs recording. Nothing about the other side is stated here.

(1) **Three role-separated surfaces: Genie One (the asking user), Genie Agents (the data team curating), Genie Code (a developer assistant).** A vendor shipping this three-way split as a product taxonomy suggests the boundary is inherent to the problem rather than incidental — and its third surface is pointed at *writing code*. The question: whether the asking user, the curating operator and an outside technical agent get three distinct surfaces, and what the third surface is pointed at — writing code, or operating the deployment. → `docs/spec/agent_ops.md`, `docs/spec/mcp_server_forward.md`, `docs/spec/service_seam.md`.

(2) **⚠️ "Genie Agents were formerly known as Genie Spaces."** A rename, recorded because the older term is the one in circulation — existing `nl2sql/` entries use the "Genie spaces" vocabulary — so a reader checking any citation of it against current docs will not find the term. The question: which name a citation of this vendor should carry today. → `docs/research/competitors/COMPARISONS.md`.

(3) **_DEFER on mechanism — this page states none._** Whether Genie writes SQL, executes it, or shows it is not addressed here; those questions are answered in the two sibling docs and read there. Recorded so the gap is not re-investigated.

(4) **The pricing window is the fact with the shortest shelf life in this corpus.** Free through 2027-01-31 for user seats. Any competitive-economics argument built on this expires on that date — flagged per this directory's inline-expiry rule.
