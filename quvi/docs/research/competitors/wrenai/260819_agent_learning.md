# How the agent learns over time

## Overview
- **Vendor**: Wren AI
- **Product**: Wren AI OSS
- **Subsystem**: agent-learning
- **Doc URL**: https://docs.getwren.ai/oss/concepts/agent_learning
- **Captured at**: 2026-08-19
- **Topics**: confirmed NL→SQL pairs, knowledge/sql, knowledge/rules, Grill mode, wren memory store, git-reviewable context, compounding learning, promotion gate

## Summary
Learning accumulates as **four version-controlled artifacts**: MDL (`models/`, `views/`, `relationships.yml`), `knowledge/rules/` (business rules and operating policies), `knowledge/sql/` — **"confirmed natural-language-to-SQL pairs, one markdown file each"** — and a derived memory index under `.wren/memory/` that is rebuilt automatically. The stated loop: a user executes a query successfully, then `wren memory store` **"persist[s] the confirmed pair,"** and **"every confirmed answer can feed memory, so the next question, and the next dashboard, starts further ahead."**

Two review points are named. In **"Grill mode"** the agent proposes context changes and **"waits for review"** before anything is written. And all context changes are **"reviewable, version-controlled artifacts"** — the gate is a git/pull-request workflow. **Nothing enters the reusable layer silently.**

**What the page never does is name the confirming authority.** It says "you answer," "the team," and implies PR review — the process is team-driven rather than role-specific. There is no operator role, no approval state machine, and no criterion a pair must meet.

## Snapshot context
The mechanism behind the "confirmed pairs" that [Architecture](260814_architecture.md) shows being retrieved, and the practical counterpart to [Correctness](260819_correctness.md) — that page asserts trustworthiness, this one shows the gate that actually produces the trusted artifact. The retrieval side is [Memory system](260819_memory_system.md).

## Key Insights

### The four artifacts
| Artifact | Path | Durability |
|---|---|---|
| Semantic model | `models/`, `views/`, `relationships.yml` | durable, versioned |
| Business rules | `knowledge/rules/` | durable, versioned |
| Confirmed NL→SQL pairs | `knowledge/sql/*.md`, one file each | durable, versioned — "source of truth for recall" |
| Retrieval index | `.wren/memory/` | derived, rebuilt automatically, gitignored |

### The gate is git, not a role
Grill mode proposes-and-waits; everything lands as reviewable files under version control. This is a genuinely strong *process* gate — a diff, a reviewer, a history — but it is a **software-engineering** gate, not a **domain-adjudication** gate. It answers "did a human look at this change" and not "is this pair correct."

### What one markdown file per pair implies
The unit of reuse is a document, not a row, which makes the corpus greppable, forkable and diffable, and makes the lexical fallback in [Memory system](260819_memory_system.md) viable at all.

## Practical Takeaways
- Making accumulated context a git artifact rather than application-database rows is a real design choice with real benefits — reviewable, portable across environments, inheritable by "the team."
- "Confirmed" is doing heavy lifting in this documentation while remaining undefined. Read it as "a human ran it and chose to keep it."
- A promotion path with no named authority and no criterion still beats silent accumulation — the bar to clear here is not zero.

## Related Posts
- [Correctness](260819_correctness.md)
- [Memory system](260819_memory_system.md)
- [Architecture](260814_architecture.md)
- [Cortex Analyst Verified Query Repository](../snowflake/260814_verified_query_repository.md)

## Competitive read

**A confirm-and-persist loop behind a git gate — and the gate is stronger than the archive has been recording it.**

(1) **The loop: execute → confirm → persist → recall as material for the next question.** The question this bears on: whether a production answer becomes reusable material only after an explicit confirmation step, and what that step is. → `docs/spec/suggestion.md`.

(2) **⭐ Correcting the archive's own prior read: Wren's gate is not weak, it is a *different kind* of gate.** The archive's standing line — from [the VQR read](../snowflake/260814_verified_query_repository.md) and [Architecture](260814_architecture.md) — is that Wren "says confirmed without saying by whom," filed alongside Snowflake's optional-free-text `verified_by` as the same laxity. That flattens a real distinction. Snowflake's field is an *honour-system annotation*; Wren's is a **pull request** — proposal, diff, reviewer, history, and an explicit "waits for review" step. The question this decides: whether a promotion gate is a change-control step (a diff and a reviewer) or a domain adjudication. **The two vendors are not on one ladder; Wren's gate should stop being cited as equivalent to Snowflake's.** → `docs/spec/sl_version.md`.

(3) **What the gate does not carry: a criterion.** Wren has review *procedure* with no adjudication *standard*: no state machine, no named role, no stated criterion, and — per [Correctness](260819_correctness.md) — no measurement the promoted pair is checked against. A PR reviewer can approve a plausible-looking wrong pair without violating any rule in the documentation. So Wren's gate decides *who may write*; the question it leaves open is *what may be called true* — whether a promotion carries an explicit authority contract and a stated criterion, and whether the machine is ever given the judgment of *which* SQL is correct. → `docs/spec/suggestion.md`, `docs/spec/voc.md`.

(4) **What the artifact is for.** Wren's `knowledge/sql/` is **recall material** — few-shot fuel for the next question, the same role as Snowflake's VQR — and nothing in the documentation grades a run against it. The question this decides: whether the confirmed corpus is prompt material only, or also the scoring instrument that grades runs and tunes the retriever — material that only feeds a prompt can afford a loose gate; material that *defines correctness* cannot. → `docs/spec/sql_eval.md`, `docs/spec/semantic_layer_retrieval.md`.

(5) **Something worth borrowing.** "One markdown file per pair, in the repo, reviewed as a diff" is a better authoring-ergonomics story than an admin screen, and it is why their corpus works under a grep fallback. `Q?: should an operator-curated gold set also exist as a reviewable file in the customer's own VCS?` → `docs/spec/suggestion.md`.
