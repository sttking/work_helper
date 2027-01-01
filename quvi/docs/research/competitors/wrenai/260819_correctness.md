# Preventing hallucination — Wren's correctness model

## Overview
- **Vendor**: Wren AI
- **Product**: Wren AI OSS
- **Subsystem**: correctness
- **Doc URL**: https://docs.getwren.ai/oss/concepts/correctness
- **Captured at**: 2026-08-19
- **Topics**: hallucination prevention, dry-plan validation, fail-loudly, five-layer constraint stack, skills, MDL scoping, plan-time reference errors, absence of evaluation

## Summary
Wren's answer to hallucination is **architectural constraint, not measurement**. Hallucination is framed as "a context problem, not a model capability problem," and five layers are stacked to constrain the agent: **Skills** (enforce workflow steps), **MDL** (restrict queryable objects to declared models), **Memory** (retrieve only relevant schema), **Plan + Validate** (`wren dry-plan` expands and validates before execution), and **Connectors** (execute at the source). The operating principle is to **"fail loudly when the agent guesses"** — "bad references fail at plan time with a clear error, not silently in production," and the agent "retries with the right info instead of running broken SQL."

**The load-bearing absence, stated precisely: the page carries zero accuracy measurements, benchmarks, evaluation sets, or ground-truth comparisons — on the vendor's own dedicated correctness page**, with no stated hedge about residual failure modes. This is an absence *in the documented correctness model*, not in the codebase: the repo ships an `evals/` directory and the README lists an **"eval runner"** among its correctness primitives (§"The eval runner exists — what that does and does not change"). The two facts together are the finding: Wren has measurement **as developer tooling**, and does not place it in the trust story it sells.

> ⚠️ **Scope correction (2026-08-20).** This page is `docs.getwren.ai/**oss**/` and **Wren AI is open core** — see [Open core boundary](260820_open_core_boundary.md). Competitive read (2) below concludes that Wren, like Snowflake, is *absent from the axis* of an operator-adjudicated promotion gate. That is an absence from **the free tier's documentation**. AI-assisted context preparation and Agentic Mode are commercial, and a per-deployment correctness artifact — if one exists — would live there. The comparison stands as one made against the free tier's documentation; it does not license the sentence "three independent vendors stopped at the same place" as a claim about the vendors. **Resolved same-day, and it splits.** [Commercial tier §(1)](260820_commercial_agentic_mode.md): Enterprise Cloud ships an *"Evaluation Framework & Thread Tracing,"* so read (4)'s conclusion — evaluation is developer tooling, not a per-deployment operator artifact — is **overturned**, not re-scoped. Read (2) goes the other way and **strengthens**: the paid tier documents no approval or verification workflow either (*"Anyone on the project can curate it"*), so "three independent vendors stopped at the same place" now holds on paid-tier evidence at the third vendor as well.

## Snapshot context
The correctness claim behind the runtime in [Architecture](260814_architecture.md) and the catalog in [MDL](260814_mdl_modeling_definition_language.md). Read together with [Agent learning](260819_agent_learning.md), which is where "confirmed" pairs enter the reusable layer — this page asserts trust, that page shows the gate that produces it.

## Key Insights

### The five constraint layers
| Layer | What it constrains |
|---|---|
| Skills | the agent's workflow steps |
| MDL | which objects are queryable at all (declared models only) |
| Memory | which schema context reaches the prompt |
| Plan + Validate | reference correctness, before execution |
| Connectors | where execution lands |

> 🔁 **A sixth control shipped on 2026-08-20, and the page above does not describe it** (found by `competitor-sync` on 2026-08-21, repo commit `ce9513d6`, *"fix(wren): accept only read-only SELECT statements in the query path"* — `core/wren/src/wren/policy.py`, +117, with 129 lines of new policy tests). The module docstring now names **two independent controls**: *"**Read-only statements** — always on … Only SELECT-family queries are accepted"* and *"**Strict mode** — opt-in"* (the pre-existing MDL-scoping and denied-function check). The stated reason is a runtime fact worth keeping: *"The planned SQL is handed to a connector and executed verbatim, and several connectors run with `autocommit=True`, so a write that reaches the database is durable."*
>
> **It is an allow-list, and the code says why.** Permitted roots are `Select`, `SetOperation`, `Subquery`, `Values`; forbidden nodes are enumerated (`Alter`, `Analyze`, `Block`, `Command`, `Copy`, `Create`, `Delete`, `Drop`, `Grant`, `Insert`, `Into`, `Lock`, `Merge`, `Set`, `TruncateTable`, `Update`, `Use`) *"because sqlglot's `exp.DDL`/`exp.DML` marker classes do not cover them all"*, and a **second net** on those marker classes catches *"a mutating node type introduced by a future sqlglot upgrade."* The comments name the specific evasions each entry closes — `Block` for `SELECT 1; DROP TABLE t`, `Into` for T-SQL `SELECT … INTO t2`, and `Command`, sqlglot's fallback for syntax it cannot model, *"which is why this is an allow-list and not a deny-list."* `Lock` (`FOR UPDATE`/`FOR SHARE`) is refused with a measured caveat: the row mark currently lands on a generated CTE that PostgreSQL takes no blocking lock for, *"but that is an accident of how the rewriter wraps the query, and the connector holds a long-lived connection it never commits."*

### What "correctness" means here
It means **referential validity checked before execution**, not answer correctness. `wren dry-plan` expands modeled SQL and surfaces errors before the database is touched; an invalid model or column reference is an error at plan time. Nothing on the page verifies that a *valid* query answers the question that was asked.

### The framing quote
Hallucination is "a context problem, not a model capability problem." The remedy is therefore to narrow what the agent can reach, not to measure what it produced.

### What is absent *from this page*
- No evaluation set, gold set, or ground-truth SQL named as part of the correctness model.
- No benchmark, no accuracy figure, no success-rate claim.
- No LLM-judge, rubric, or any grading mechanism.
- No stated limits — the architecture is presented as sufficient, with no hedge about what still fails. (Notably *less* hedged than [MDL](260814_mdl_modeling_definition_language.md), which volunteers "the result is not magic accuracy. It is better grounding.")

### The eval runner exists — what that does and does not change
Checked directly against the repository on 2026-08-19, because the claim "they have no evaluation" is the kind that gets refuted by one directory listing:

- `Canner/WrenAI` (Apache-2.0, ~17.3k stars) has a top-level **`evals/`** directory, and the README lists **"eval runner"** alongside "rich schema retrieval, dry-plan validation, structured errors with hints, value profiling" as delivered correctness primitives. ~~`wren-ai-service` carries its own evaluation-framework documentation.~~
- No public benchmark result, and no named academic benchmark (Spider/BIRD) surfaced in what was examined.

> 🔴 **Source correction (2026-08-20, from the cloned repo at `~/src/ref/WrenAI`, `main` @ `2e87902e`).** The struck sentence pointed at a path that **does not exist in the shipping product**. `wren-ai-service/` was deleted from `main` on **2026-05-04** (`4efc3245`, "remove legacy WrenAI modules", 810 files / −161,579 lines, taking `wren-ui/` with it) and survives only on the **`legacy/v1`** branch — see the pivot note in [Architecture](260814_architecture.md). So its evaluation-framework docs describe *Wren GenBI Classic*, not the CLI/MDL product this page is about.
>
> **What `evals/` actually contains is one directory, `spodbtify_ab`** — a single A/B eval comparing two ways of turning one DuckDB database into a Wren semantic layer, scored over **20 Spotify-playlist analytical questions**, run by a standalone `run_eval.py` with no `wren eval` CLI subcommand. Its README states it is "intentionally agent-agnostic … not tied to Claude Code."
>
> **This narrows the evidence but strengthens the conclusion.** The bolded statement below was hedged against an evaluation framework that turns out not to ship: what ships is one 20-question comparison of *authoring workflows*, which is developer-side pipeline tooling by construction. "Evaluation is not a per-deployment artifact a customer's operator owns and adjudicates" is now the stronger reading, not the cautious one.
- **So the accurate statement is not "Wren has no evaluation." It is that evaluation is *developer-side tooling for the pipeline*, and is not part of the correctness model the product documentation presents, nor — on the evidence of [Agent learning](260819_agent_learning.md) — is it a per-deployment artifact a customer's operator owns and adjudicates.**

## Practical Takeaways
- "Fail loudly at plan time" is pre-execution validation, which is this product class's floor, not a differentiator. → `docs/spec/nl2sql_runtime.md`.
- A vendor can build a complete correctness *story* out of constraint layers alone, with no measurement anywhere in it. Buyers rarely notice the difference, which is precisely why the distinction has to be made explicit rather than assumed.
- Constraint prevents *invalid* SQL. It has no purchase on *valid-but-wrong* SQL, which is the failure mode that matters at a bank.

## Related Posts
- [Agent learning](260819_agent_learning.md)
- [Architecture](260814_architecture.md)
- [Cortex Analyst Verified Query Repository](../snowflake/260814_verified_query_repository.md)

## Competitive read

Seven vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

⭐ **The evidence is stronger than expected because of *where* the absence sits.** A missing eval set on a connectors page proves nothing. A missing eval set on the page titled "preventing hallucination" is a positional statement.

(1) **Prevention, not adjudication — all five layers operate *before* the query runs.** Constrain the surface, validate the references, fail at plan time; nothing on the page verifies that a *valid* query answers the question asked. The question this decides: whether "correctness" means *"can this SQL run?"* or *"is this the right answer?"* — and whether pre-execution validation is followed by any deterministic grading of the result against gold. → `docs/spec/nl2sql_runtime.md`, `docs/spec/sql_eval.md`.

(2) **The absence of an adjudicating authority now holds across three vendors, and it is no longer a plausible coincidence.** [Snowflake's VQR](../snowflake/260814_verified_query_repository.md) makes `verified_by` optional free text; Wren's confirmed pairs name no confirming authority ([Agent learning](260819_agent_learning.md)); Wren's correctness page has no scoring instrument at all. The three are not stricter or looser on the same axis — they are absent from it. The question: whether machine-proposed SQL passes an operator-adjudicated promotion gate before it becomes reusable, and whether the machine is allowed to "judge correctness or declare completion." → `docs/spec/suggestion.md`.

(3) **The empirical footing for a "necessary condition" claim.** The vendor with the closest thesis in this archive — question-time binding over a definition layer — has the definition layer and **not** the correctness contract, and says so by omission on the page where it would have to appear. The question: whether the necessary condition for question-time binding is a versioned definition layer alone, or that layer *with a contracted correctness set* — and how scarce that second half is among vendors. → `docs/spec/sql_eval.md`, `docs/spec/sl_version.md`.

(4) **The counterweight was checked, and it bit — the claim had to be narrowed.** A first draft of this document asserted the absence outright. The repository check found `evals/` and an "eval runner" in the README's correctness primitives, so **"Wren has no evaluation" is false and must never be said.** What survives is narrower and still decisive for (1)–(3):

| | Wren |
|---|---|
| Eval tooling exists | ✓ `evals/`, eval runner |
| Named in the product's correctness story | ✗ absent from the correctness page |
| A **per-deployment** gold set the customer's operator owns | ✗ not evidenced |
| Drives retrieval tuning against a held-out objective | ✗ not evidenced |

The difference each row measures is **whose instrument it is.** Wren's eval measures Wren's pipeline, for Wren's developers. The question: whether evaluation is developer-side pipeline tooling or an artifact of the *customer's deployment*, adjudicated by *their* operator and feeding the retriever's tuning loop — the distinction a bank's risk committee can act on. → `docs/spec/sql_eval.md`, `docs/spec/suggestion.md`, `docs/spec/semantic_layer_retrieval.md`.

(5) **Refresh trigger for this file.** Two things would move the read: a published benchmark result from Wren, or eval becoming a *customer-facing, per-project* artifact in the docs rather than repo tooling. Either would collapse the gap in (4). Re-fetch before citing this in anything external.

(6) **⭐ The 2026-08-20 read-only gate is a deterministic AST allow-list — no model, no pool, no threshold, and no per-deployment tuning.** It answers exactly one question, *"is this statement a write?"*, which is decidable from the parse tree and needs no judgment; the code even carries the reason a deny-list would have failed (`Command` is sqlglot's fallback for syntax it cannot model). A wider question — whether a statement is safe to *send to this customer's database at all* — is not decidable syntactically, so the two kinds of control are complements, not rivals. *(2026-12-18: the MCP server now adds a second always-on, parse-level refusal beside it, for data and file readers and file-path table names, set by the host because the SQL comes from an agent; the opt-in strict mode that confines tables to the MDL is unchanged. The read-only gate itself still answers only the write question. See [MCP server](260819_mcp_server.md).)* The question: whether write-rejection is a parse-level floor, a judged and learned gate, or both stacked. `Q?: does an unconditional, deterministic write-rejection sit *underneath* the judged gate, or is the judged gate the only thing between the agent and a customer's production database?` → `docs/spec/query_guard_and_predict_timeout.md`, `docs/spec/nl2sql_runtime.md`.

(7) **A runtime fact worth noting regardless.** Wren's stated motive — *"several connectors run with `autocommit=True`, so a write that reaches the database is durable"* — is a property of connector defaults, not of their architecture, and it applies to any product that hands a SQL string to a driver. `Q?: which connections carry autocommit, and what would that make durable?` → `docs/spec/nl2sql_runtime.md`, `docs/spec/sql_execution.md`.
