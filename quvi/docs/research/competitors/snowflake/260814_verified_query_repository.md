# Cortex Analyst Verified Query Repository

## Overview
- **Vendor**: Snowflake
- **Product**: Cortex Analyst
- **Subsystem**: cortex-analyst
- **Doc URL**: https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-analyst/verified-query-repository
- **Captured at**: 2026-08-14
- **Topics**: verified queries, VQR, few-shot examples, gold SQL, curation, onboarding questions, confidence field, logical column names

## Summary
The Verified Query Repository (VQR) is a list of `(question, SQL)` pairs stored inside the semantic model and used to raise Cortex Analyst's accuracy. When an incoming question resembles a stored one, Cortex Analyst **uses that query as the basis for generating its answer — adapted, not copied verbatim** — and reports which entry it drew on through a `confidence` field in the API response. The load-bearing detail is what "verified" means here: `verified_by` is an **optional free-text field with no approval workflow behind it**, and the SQL must be written against the semantic model's *logical* names, not the physical schema.

## Snapshot context
The curated-examples channel of the semantic model specified in [Semantic View YAML Specification](260814_semantic_view_yaml_spec.md), where it appears as the `verified_queries[]` array. It is an author-maintained example set: a person writes the question and the SQL, by hand or through the Streamlit generator. The question that authoring model decides — whether a curated example set is written by an operator or mined from what production actually asked, and what a pass rate over an operator-invented distribution can measure — has its other side at `docs/spec/suggestion.md`.

## Key Insights

### The record
```yaml
verified_queries:
  - name: <string>                       # descriptive name
    question: <string>                   # the NL question it answers
    verified_at: <int>                   # optional — UNIX epoch seconds
    verified_by: <string>                # optional — verifier's name
    use_as_onboarding_question: <bool>   # optional — surface as a starter question
    sql: <string>
```
"The question doesn't need to be a complete sentence, or actually in the form of a question."

### How it is used at question time
- **"When the user's question is similar to a query in the Verified Query Repository (VQR), Cortex Analyst uses that query to generate the SQL query in its response."**
- "Cortex Analyst then leverages relevant SQL queries from the repository when answering similar questions." — the stored SQL is a *basis for generation*, adapted to the actual question, not replayed.
- **"To see which verified query was used, see the confidence field in the API response."** The influence is observable to the caller.

### "Verified" is a label, not a gate
- `verified_by` holds "the name of the person who verified the query" and is **optional**. No approval workflow, enforcement mechanism, or reviewer role is described anywhere on the page.
- The risk is named without a mechanism attached: **"Invalid or inaccurate queries can negatively impact Cortex Analyst's performance and accuracy."**
- The stated bar is an instruction to the author: "Ensure that the SQL queries are syntactically correct and actually answer the posed questions; this is the essence of a verified query."

### The naming rule — logical, not physical
- **"Verified SQL queries must use the names of the logical tables and columns defined in the semantic model, not those in the underlying dataset."**
- "The columns used in the query are the logical columns defined in the model's table."

### Authoring paths
Hand-edit the semantic model YAML, or use Snowflake's open-source Streamlit-based semantic model generator, which "provides an interactive interface for query generation and validation" and lets an author add verified queries "without needing to concern yourself with SQL or YAML syntax."

### No stated limits
No cap on repository size, no retrieval `k`, no similarity threshold, and no described behaviour when several verified queries match.

## Practical Takeaways
- A curated example set that is *adapted rather than replayed* keeps the agent's generality while steering it — but it also means a wrong verified query silently biases neighbouring questions, not just its own.
- Reporting which example was used (`confidence`) makes the influence auditable after the fact, which is the minimum needed to debug a bad answer.
- Writing gold against *logical* names couples ground truth to the catalog: rename a logical column and every verified query referencing it must move with it.
- `use_as_onboarding_question` doubles the repository as the product's cold-start UX.

## Related Posts
- [Semantic View YAML Specification](260814_semantic_view_yaml_spec.md)
- [Cortex Analyst](260814_cortex_analyst_overview.md)
- [Use trusted assets / Create and manage a Genie Agent](../databricks/260814_genie_agent_setup.md) — Databricks' equivalent channel
- [Curate an effective Genie Agent](../databricks/260814_genie_curation_best_practices.md)

## Competitive read

Five vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

(1) **⭐ Verified SQL must be written against the semantic model's logical names, not the physical dataset.** "Verified SQL queries must use the names of the logical tables and columns defined in the semantic model, not those in the underlying dataset." The consequence is on the page's own terms: a verified query moves whenever a logical name moves, and a catalog error propagates *into* the examples that are supposed to correct it — coherent for an example set that is not an evaluation set, but a real coupling. The question this decides: what schema ground-truth SQL is written against, and whether it stays independent of semantic-layer curation — at authoring time and, separately, at grading time. → `docs/spec/sql_eval.md`, `docs/spec/suggestion.md`.

(2) **"Verified" is an honour-system label.** `verified_by` is optional free text with no workflow, reviewer role, or enforcement behind it; it records a name, not a basis, and nothing selects on it. The failure is named — "invalid or inaccurate queries can negatively impact Cortex Analyst's performance and accuracy" — and no mechanism ships against it. The question: who holds the authority to admit a `(question, SQL)` pair into the curated set, whether any single signal carries that authority on its own, and whether an admission records the grounds it rested on so that it can later be retracted. → `docs/spec/suggestion.md`, `docs/spec/voc.md`.

(3) **Adapted, not replayed.** Cortex Analyst retrieves a similar verified query and *generates from it* — "uses that query to generate the SQL query in its response" — so the curated snippet is a steer, not a lookup table. (Compare [Databricks](../databricks/260814_genie_curation_best_practices.md), which takes the opposite branch and labels a response `Trusted` when a parameterized example matches exactly.) The question: whether a retrieved curated snippet is inlined and adapted by the agent or replayed verbatim, and whether a retrieval miss is cheap enough that no confirmation stage is needed. → `docs/spec/semantic_layer.md`, `docs/spec/semantic_layer_retrieval.md`.

(4) **The `confidence` field names which verified query influenced the answer.** "To see which verified query was used, see the confidence field in the API response" — the influence of a curated example is disclosed to the caller, which is the minimum needed to debug a bad answer after the fact, and a vendor shipping it is mild evidence that "which curated snippet did this answer lean on" has a real consumer. The question: which influences on a generated SQL are disclosed — substituted codes, retrieved snippets, selected models — and in what form. `Q?: is which retrieved expression or selected model shaped a generated SQL disclosed to the caller, and how?` → `docs/spec/code_mapping.md`.

(5) **`use_as_onboarding_question` is free cold-start UX from an asset already being maintained.** A verified query doubles as a starter question with one boolean. The question: whether a curated gold set is also what fills the empty screen, and in which direction that link runs. → `docs/spec/starter_question.md`.
