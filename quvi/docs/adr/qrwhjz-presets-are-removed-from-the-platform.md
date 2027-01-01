# qrwhjz. Presets are removed from the platform — Decision Record

> Date: 2026-12-17
> Decision: quvi-platform has no presets. A conversation keeps its own model and effort, started from the person's account choice; the tools a Group turns off are its only narrowing; subagent limits are deployment settings; the platform's empty conversation offers the visible apps' and the Universe's Starter Questions. The layers, revisions, a conversation's pin and the product presets `chat`, `edit` and `review` go, with their tables and columns.
> Rejected: keeping presets as a narrowing layer for the organization — the Group already narrows tools and models per Universe, and a second layer that also narrowed made people ask which one won; keeping `edit` as a preset — its rule (edit on a Branch, read before editing) is already in quvi-data's own MCP instructions and QuviBot skill, where any client that attaches quvi-data gets it; keeping `review` — what runs with no person present is #10941's, not a preset's.
> 영향 도메인: preset (retired), starter_question, orchestrator_adapter, platform_identity, llm_provider, agent_custom_context, audit_log, conversation_list, quvi_app, market

## 1. Context

Presets were the platform's named setups: a product layer from a file, an organization layer and a person layer composed into one, recorded as revisions, pinned to a conversation when it opened, with the product shipping `chat`, `edit` (the Semantic Layer maintenance QuviBot had been) and `review` (unattended follow-up). They carried instructions, model and effort, tools turned off, a skill and memory narrowing, subagent limits, a sandbox and orchestrator requirement, and Starter Questions.

Issue #10942 makes quvi-agent an agent that knows no particular MCP server; the CTO decided that presets go with it (Q6 on the issue). Several of a preset's parts had come to be owned elsewhere: a Group narrows tools and models (PID-I31), the person's account holds a default model and effort, an app and a Universe give Starter Questions, and the `edit` preset's instructions repeated what quvi-data's MCP surface already tells every client.

## 2. Decision

- A conversation holds its own model and effort (AGH-C15). Opening takes what the request names, else the person's account choice; the owner may choose again between turns. Nothing is pinned beyond that choice.
- What a Group turns off is not offered to a turn and not run, wherever the tool comes from (PID-I31, AGH-I27). The permission that sets it is renamed `platform.group-restriction.write`; a Custom Role bound under the old name `platform.org-preset.write` still holds it.
- How many subagents run at once and how deep they go are deployment settings (`quvi.agent.nativeloop.max-subagents`, `max-depth`), defaulting to what the product preset left them at (3 and 1).
- The platform's empty conversation offers the visible apps' Starter Questions, then the Universe's (SQ-C13, SQ-I44, SQ-I45). Organization and person lists go.
- The tables `quvi_platform_preset` and `quvi_platform_preset_revision`, the preset columns of the session, participant and workflow rows, and their text are dropped (changeset v1.0.18). A conversation's override from before is not carried over: such a conversation answers with its owner's default model and the model's own effort.
- Audit Log lines of a preset change recorded before stay and still display; no new ones are written.

## 3. Why

A preset layered the same narrowing the Group already gives, but per deployment rather than per Universe, and the composition rules (who may widen what, which layer wins) cost a screen, a history and a pin for each conversation. With the Group owning restrictions and the account owning a person's defaults, a preset had nothing left that only it held. The `edit` preset's value was its instructions, and instructions belong to the server whose tools they describe: quvi-data's MCP instructions and its QuviBot skill already say that edits land on the working Branch, never on main, and that a value is read before it is edited, so any client attached to quvi-data — Claude Code included — follows the same rule without the platform repeating it.

## 4. Consequences

- **`preset.md`** — retired; its prefix `PST` and its numbers stay empty. Where its surviving rules went: PST-I11 → SQ-I44, PST-I12 → SQ-I45, PST-C5 → SQ-C13, PST-C6 → AGH-C15, PST-I9 → PID-I31.
- **`agent_custom_context.md`** — ACC-I28 (a preset narrows which items load) is an empty ID.
- **`orchestrator_adapter.md`** — AGH-I27 says what a conversation runs with reaches the turn; AGH-C15 is new.
- **`platform_identity.md`** — PID-I16 row 1 and PID-I31 name the Group restriction Permission and drop the preset layers.
- **`llm_provider.md`** — LLM-I24 reads the conversation's choice without a preset.
- **`starter_question.md`** — SQ-I44, SQ-I45 and SQ-C13 are new.
- **`audit_log.md`** · **`conversation_list.md`** · **`quvi_app.md`** · **`market.md`** — references to presets removed.
