# Curate an effective Genie Agent

## Overview
- **Vendor**: Databricks
- **Product**: Databricks AI/BI
- **Subsystem**: genie
- **Doc URL**: https://docs.databricks.com/aws/en/genie/best-practices
- **Captured at**: 2026-08-14
- **Topics**: curation workflow, SQL expressions, example SQL, text instructions, benchmarks, upvote/downvote, metric views, anti-patterns, iterative tuning

## Summary
The richest document in the Genie set: a 12-step curation method plus an explicit **priority ordering over instruction kinds — SQL expressions first, example SQL queries second, natural-language text instructions only as a last resort.** It tells curators to start with 5 or fewer tables, be their agent's own first user, build a benchmark question set to score accuracy systematically, and collect upvote/downvote feedback from real business users. Its anti-pattern list is unusually specific, including a flat prohibition on shipping AI-generated column descriptions without manual verification.

## Snapshot context
The method behind the configuration surfaces enumerated in [Create and manage a Genie Agent](260814_genie_agent_setup.md). This is where Databricks states, in its own words, the asset-reuse position cited at `docs/research/competitors/COMPARISONS.md`.

## Key Insights

### The instruction hierarchy — the document's central claim
> **"Prioritize SQL expressions and example SQL over text instructions: Use SQL expressions to define business semantics like metrics and filters."**

| Rank | Kind | Use for |
|---|---|---|
| 1 | **SQL expressions** | metrics, filters, dimensions representing standard business concepts (`revenue`, `active_customers`) |
| 2 | **Example SQL queries** | complex, multi-part or ambiguous questions, as complete verified queries |
| 3 | **Text instructions** | *last resort* — clarification triggers, summary customization, terminology |

**What does not belong in text instructions**: vague guidance like "ask clarification when needed"; metric or filter definitions that could be SQL expressions; query patterns that could be example queries; anything conflicting across kinds.

**What does belong**: specific clarification triggers with exact conditions and required actions; summary customization (language, formatting, citations, date ranges); consistent business terminology.

### The 12-step workflow
Start minimal (**5 or fewer focused tables**) → assign to a SQL-proficient analyst → define audience and topic scope → add column synonyms and descriptions scoped to the agent → enable prompt matching (automatic value matching and spelling correction) → add example SQL and SQL expressions → write targeted instructions only where SQL cannot reach → **test personally** → build benchmarks → recruit business users for validation → monitor and refine → deploy via Declarative Automation Bundles.

- **"You should be your agent's first user. After you create a new agent, start asking questions. Carefully examine the SQL generated in response…"**
- **"Curating a Genie Agent is an iterative process."**

### Evaluation
- A reviewed question can be promoted into a **benchmark question**; curators are told to test variations and different phrasings.
- Business users give **upvote/downvote** feedback; "upvotes minimize similar errors in future interactions."
- Curators watch a **Monitoring** tab of real user questions; users with CAN MANAGE can see questions asked during testing; audit logs track feedback and review requests.

### Numeric guidance
- **30** tables/views maximum; **5 or fewer** to start.
- Minimize column count; **prejoin related tables into views or metric views** to stay within the table limit.
- Metric views are called out as "particularly effective … because they pre-define metrics, dimensions, and aggregations."
- No guidance on how many example queries or benchmark questions to keep.

### Anti-patterns
- Do not include tables with ambiguous columns — resolve the ambiguity first.
- **Do not use AI-generated descriptions without manual verification.**
- Do not include unnecessary or confusing columns — **hide them instead**.
- Do not write conflicting instructions across kinds.
- Avoid too many text instructions; long conversations make prioritization struggle.
- Text instructions alone cannot influence summary generation.
- Dashboard filters do not carry into chat context when linking an existing agent to a dashboard.

## Practical Takeaways
- Ranking *executable* context above *prose* context is the strongest claim here: business semantics belong in SQL the engine can reuse, not in instructions the model must interpret.
- "Be your agent's first user" plus a benchmark set plus end-user voting is a complete, low-ceremony evaluation loop — no separate tooling implied.
- A prohibition on unverified AI-generated descriptions is a governance stance, and a cost: it caps how far curation can be automated.
- The guidance to prejoin into views to fit a table cap is remodelling work charged to the customer.

## Related Posts
- [Create and manage a Genie Agent](260814_genie_agent_setup.md)
- [Genie](260814_genie_overview.md)
- [Cortex Analyst Verified Query Repository](../snowflake/260814_verified_query_repository.md)
- [Optimize your data model](../thoughtspot/260814_spotter_model_optimization.md)

## Competitive read

Six vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

(1) **⭐ Executable snippets rank above prose as the carrier of business semantics.** SQL expressions first, example queries second, text instructions last — and the stated reason is that a metric or filter which could be an expression should not be a sentence. The question this decides: what the durable unit of business meaning is, and whether such a unit reaches the agent as first-class context or as a hint beneath prompt text. → `docs/spec/semantic_layer.md`, `docs/spec/semantic_layer_retrieval.md`.

(2) **⭐ AI-generated descriptions are prohibited outright without manual verification.** A blanket rule — the honest response when nothing can tell a safe auto-label from an unsafe one — and it caps automation at zero. The question: whether an auto-generated label may be admitted without a person, and what is wrong when an admitted one is wrong. → `docs/spec/column_label_gate.md`.

(3) **Benchmark questions are promoted from reviewed real questions, and business users upvote or downvote — the vote said to "minimize similar errors in future interactions."** Two questions: what a promoted answer becomes (a graded standard, or a diffuse behavioural signal), and whether a solicited vote is admitted as a signal at all at per-customer deployment scale, where an explicit signal may never accumulate past its own response bias. → `docs/spec/suggestion.md`, `docs/spec/voc.md`.

(4) **"Be your agent's first user."** The first curation instruction is that the author personally interrogate the freshly curated agent and read the generated SQL, before any failure exists to debug. `Q?: is there an operator loop for smoke-testing a newly imported or heavily edited branch before merge, as distinct from failure-driven test runs and from retrieval preview?` → `docs/spec/agent_ops.md`, `docs/spec/semantic_layer_retrieval.md`.

(5) **Metric views are recommended because they "pre-define metrics, dimensions, and aggregations."** Read alongside [Snowflake's optional four-way classification](../snowflake/260814_semantic_view_yaml_spec.md), this is a second vendor where pre-classification is *offered and encouraged* rather than binding — the distinction between a role that exists and a role that binds. → `docs/spec/semantic_layer.md`, the place that names which vendors bind a declared role.

(6) **Prejoin into views to fit the 30-table cap** — remodelling work charged to the customer, the same tax flagged in [Create and manage a Genie Agent](260814_genie_agent_setup.md). The question is whether catalog scale is handled by the customer reshaping tables or by the product narrowing what the agent sees. → `docs/spec/semantic_layer_retrieval.md`.
