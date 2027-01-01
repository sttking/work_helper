# Cortex Analyst

## Overview
- **Vendor**: Snowflake
- **Product**: Cortex Analyst
- **Subsystem**: cortex-analyst
- **Doc URL**: https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-analyst
- **Captured at**: 2026-08-14
- **Topics**: text-to-SQL, semantic model, natural language query, multi-turn, LLM routing, REST API, governance boundary, model selection

## Summary
The product page for Snowflake's natural-language-to-SQL service. Cortex Analyst takes a question plus a semantic model (a YAML file on a stage, or an inline reference to a semantic view), routes it to an LLM, **generates SQL directly with no intermediate representation, and executes that SQL** against a Snowflake virtual warehouse. Model choice is Snowflake's, not the caller's, from a ranked preference list. The page's most useful content is its stated limits: no access to prior query *results*, questions must be answerable by SQL alone, and long conversations degrade.

## Snapshot context
The entry point for the vendor whose runtime is the closest direct counterpart to the one described at `README.md`. Where [Semantic View YAML Specification](260814_semantic_view_yaml_spec.md) defines the catalog this service reads and [Verified Query Repository](260814_verified_query_repository.md) defines its curated-example channel, this page defines the runtime: what happens between a question arriving and rows coming back.

## Key Insights

### Direct SQL generation, and execution included
- The flow is: question → semantic model → LLM → SQL → execution on a Snowflake warehouse → result. There is **no intermediate JSON/IR stage** described anywhere.
- "The generated SQL queries are executed against the scalable Snowflake engine, ensuring industry-leading price performance."
- SQL is returned in the `messages` field with type `"sql"` and property `"statement"`, so a caller can read the statement as well as the rows.

### Multi-turn is text-only — the stated limit
- **"Cortex Analyst doesn't have access to results from previous SQL queries."** Prior messages and prior SQL are passed in the `messages` field; the *rows those queries returned* are not.
- "Large language models … do not store state between requests. The full history is processed for each new query in a conversation."
- Degradation is acknowledged rather than solved: when a conversation "includes too many turns or the user shifts intent frequently," the guidance is to reset it.

### Scope boundary stated outright
- **"Cortex Analyst is limited to answering questions that can be resolved with SQL."**
- It "does not generate insights for broader business-related queries, such as *'What trends do you observe?'*" — analysis-shaped questions are out of scope by design, not by omission.

### The model is not the caller's choice
- **"You cannot choose a model directly"** — Cortex Analyst assigns one, considering region availability, cross-region inference configuration, and RBAC.
- The preference order at capture is a ranked list of five: Claude Sonnet 4.6 → 4.5 → GPT 4.1 → Arctic R1.5 → a Mistral/Llama combination. "If your role has access to none of these models, the request fails."
- Available in 9 regions (7 AWS, 2 Azure). Billing is per message processed, counting only HTTP 200 responses.

### Governance framing
- "Data stays within Snowflake's governance boundary … no data, including metadata or prompts, leaves Snowflake's governance boundary."
- "Cortex Analyst does not train on Customer Data … does not use your Customer Data to train or fine-tune any Model."
- Access requires `SNOWFLAKE.CORTEX_USER` or `SNOWFLAKE.CORTEX_ANALYST_USER`, plus SELECT on the referenced tables.

### What the page does not say
No description of ambiguity handling, clarification prompts, refusal, or error recovery. The only failure path documented is model unavailability.

## Practical Takeaways
- Direct-to-SQL with no IR is now the mainstream position among NL2SQL vendors, not a contrarian one.
- Multi-turn conversation carried as *text only* is a real product ceiling: a follow-up like "why is that number low?" cannot see the number.
- Scope is drawn at "resolvable by a single SQL query," which excludes open-ended analysis rather than attempting it.
- Model selection being vendor-owned removes a cost lever from the customer entirely.

## Related Posts
- [Semantic View YAML Specification](260814_semantic_view_yaml_spec.md)
- [Cortex Analyst Verified Query Repository](260814_verified_query_repository.md)
- [Genie](../databricks/260814_genie_overview.md) — the equivalent entry point at Databricks

## Competitive read

Five vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

(1) **No intermediate representation.** Cortex Analyst generates SQL straight from the semantic model — question → semantic model → LLM → SQL → execution — with no IR stage described anywhere. Never building one means never recruiting readers for a private grammar: the SQL-writing model, whatever adjudicates a failed run, and the customer's operator who curates the catalog and debugs a wrong answer. Direct-to-SQL is now a mainstream position, which is worth knowing before anyone proposes building an IR. (The live counter-case is [ThoughtSpot](../thoughtspot/260814_spotter_semantic_layer.md), which still runs a composer.) The question this decides: whether a grammar between question and SQL earns its place — how many parties must read and write it, whether they can carry it, and what it can and cannot express. → `docs/spec/nl2sql_runtime.md`, `docs/research/competitors/COMPARISONS.md`.

(2) **Multi-turn carries text only.** "Cortex Analyst doesn't have access to results from previous SQL queries" is a hard ceiling — the model sees prior *text* and prior SQL but not the *rows* they returned — and the page's own "reset the conversation when it gets long" guidance is the symptom. The question: what a prior turn is replayed as — a text summary, or the question, the tool call and its result together — and whether a fact such as *the previous turn returned zero rows* survives into the next turn. → `docs/spec/conversation.md`.

(3) **Analysis-shaped questions are out of scope by design.** "Does not generate insights for broader business-related queries, such as 'What trends do you observe?'" marks a boundary the vendor declines to cross rather than one it fails at. The question: whether that question class is in scope at all, and if so what answers it. → `docs/spec/nl2sql_runtime.md`.

(4) **The model is not the caller's choice.** "You cannot choose a model directly" — a vendor-ranked list of five, resolved by region, cross-region inference configuration and RBAC, and "if your role has access to none of these models, the request fails." The customer holds no cost lever. The question: who holds model selection — vendor or caller — and whether it is held per pipeline stage, so that a cheaper model can serve a simpler node. → `docs/spec/agent.md`.

(5) **Governance framing worth borrowing verbatim.** "No data, including metadata or prompts, leaves Snowflake's governance boundary" — a claim the vendor asserts as policy, alongside "does not train on Customer Data." The question: whether that boundary is asserted by contract or demonstrated by where the product runs. → `README.md`.
