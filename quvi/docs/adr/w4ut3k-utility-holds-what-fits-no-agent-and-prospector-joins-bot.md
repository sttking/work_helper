# w4ut3k. UTILITY holds what fits no agent, and Prospector joins BOT — Decision Record

> Date: 2026-11-05
> Decision: retire the PipelineType `ANALYTICS`. Prospector joins `BOT`, beside QuviBot. The rest (utterance rewrite,
>   its adversary, the Document Indexer) go to a new `UTILITY`: the nodes that fit none of the established agents
>   (NL2SQL, BOT, ORCHESTRATOR). A stored `ANALYTICS` reads as `BOT` and `UTILITY`. CONTEXT_COMPACT stays in both BOT and
>   ORCHESTRATOR and is read from either.
> Rejected: renaming `ANALYTICS` to a name for its work (`AUTHORING`) — the next node that is not authoring makes it
>   false again, as it made `ANALYTICS` false; giving Prospector a PipelineType of its own — what it leaves is QuviBot
>   edit tool names and arguments, so it is a QuviBot that runs alone; listing CONTEXT_COMPACT only under BOT — the
>   Orchestrator's use of it would no longer show; a shared type for nodes used by several agents — it rebuilds the
>   bucket this removes; rewriting stored tags at startup — a tag does not say which node it was for, and every
>   version's wiring would have to be rewritten for a value that reads correctly as it is.
> 영향 도메인: pipeline, agent_custom_context, trace

## 1. Context

`ANALYTICS` held four nodes: utterance rewrite and its adversary (one LLM call each, at authoring time), the Document
Indexer (one call per document) and Prospector (a tool loop that reads finished turns and leaves Suggestions). The
spec called a PipelineType "one per execution pattern", but these share no pattern: `PipelineNodeOrder` already gave
them no order because each is its own entry point. The name came from the custom report and Analytic Layer days, both
retired.

The bucket also bent the custom context axis. That axis says which agent an item loads into (ADR 0154), and the only
node under `ANALYTICS` that takes custom context is Prospector. The `EditContext` schema said so outright:
`ANALYTICS = Prospector`. At runtime only Prospector read the `ANALYTICS` steps; the other three resolve their row by
setting.

CONTEXT_COMPACT was listed under BOT and ORCHESTRATOR, but runtime read it only from the BOT steps, the Orchestrator's
mid-turn compaction included. The ORCHESTRATOR membership was display only, and dropping BOT would have silently
turned off the Orchestrator's compaction.

## 2. Decision

1. **Prospector is a BOT node.** It is the QuviBot that runs alone: its state is QuviBot's and its Suggestions are
   QuviBot edits held for approval. It reads the BOT steps and resolves custom context as BOT. BOT's product skills
   name `QUVI_BOT` as their node, so joining BOT does not hand Prospector the procedures done with an operator
   (Survey, Gold SQL authoring and the rest). Custom context items keep their nodes, so a BOT item chosen for quviBot
   stays there.
2. **`UTILITY` holds the nodes that fit no agent.** Its definition is what is left over, not a kind of work, so what
   lands there keeps the name true. A node that runs a tool loop or takes custom context has become an agent and
   leaves (PL-I2b). `UTILITY` is not a custom context target: it has no node that takes one, so writes are refused and
   a stored one is dropped on read (ACC-I7b).
3. **A stored `ANALYTICS` reads as `BOT` and `UTILITY`** (PL-I13). Startup seeding does not overwrite a name already
   tagged, so deployments keep `ANALYTICS` on their Prospector and rewrite prompts. Dropping it would empty the tag,
   and an empty tag is universal for prompts and response formats and `NL2SQL` for custom context. The read is wider
   than the truth for one of the two types, and the only cost is one extra entry in a prompt picker. Custom context
   reads it as `BOT` only.
4. **CONTEXT_COMPACT stays under both agents and is read from either.** The labels answer "whose turns does it
   compact", and that is both. The compaction factory now looks in the BOT and ORCHESTRATOR steps, so neither label
   carries the other agent. The runtime configuration drops its `ANALYTICS` steps and carries ORCHESTRATOR's.

## 3. Why

The axis is only worth keeping if its values say what runs where. A bucket named for its work went false once,
when an agent landed among one-shot helpers. A name that claims nothing cannot go false. The rule that a node leaves
`UTILITY` once it becomes an agent keeps the bucket from turning back into a place agents hide.

Prospector could have had its own type, but the line between it and QuviBot is who drives, not what is done. The
custom context axis already splits them by node, so one agent type loses nothing. A separate type would ask
operators to scope every BOT instruction twice for the same work.

## 4. Consequences

- **`pipeline.md`** — PipelineType redefined as the established agents plus `UTILITY` (§1, §2). New PL-I2b (what
  `UTILITY` holds and when a node leaves) and PL-I13 (retired tag read). Appendix table: PROSPECTOR under BOT, the rest
  under UTILITY; CONTEXT_COMPACT is read from either agent.
- **`agent_custom_context.md`** — ACC-I7b: a target agent must have a node that takes custom context. ACC-I5e: a
  Product skill may name its nodes, and BOT's name quviBot.
- **`trace.md`** — the `assembledNodes` note names UTILITY in place of ANALYTICS.

## 5. Intended asymmetries / exceptions

- `ANALYTICS` reads as two types for prompts and response formats, but as one for custom context. Custom context
  drops types that take none; prompts have no such filter, and a wider picker beats a universal tag.
- Classes named `AnalyticsStep`·`AnalyticsStepResolver` stay as they are: they resolve SQL_BOOKMARK_ANALYZE, an NL2SQL
  node, and never touched the `ANALYTICS` type.

## Appendix

### Changelog
- **2026-11-05** — Written.
