# k5h14q. A question picks a fixed Effort Preset per request, not a thinking level per account — Decision Record

> ⚠️ **Partially superseded by ADR [dyrhyv](dyrhyv-effort-presets-are-fixed-levels-a-person-defaults-and-test-cases-are-judged-per-level.md)** (2026-11-20) — §2's
> order gains the asking person's account default between the request and the version default. The rest stands: the
> chip's pick stays with its conversation and the personal adjustment holds no thinking level.

> Date: 2026-11-19
> Decision: Each question runs on at most one Effort Preset — `none`, `low`, `medium` or `high`. Each node config sets
> its own thinking level per preset; a version switch turns presets on and names a default. The preset comes from the
> request (the chat conversation's pick, or the API's or MCP AskData's argument), else the version default. The
> personal adjustment no longer holds a thinking level.
> Rejected: one thinking level per account applied to every node — raises nodes that never need thinking, answers with
> untested combinations, and a chat pick also changes that account's API and MCP answers; one level that yields to
> each node's own setting — on a deployment that set every node for speed the chip changes nothing while still showing
> the pick; operator-named presets in a separate list — every deployment invents its own names, so the API, MCP and
> future test cases have no shared vocabulary to name a level; an account default level — left for later, a request
> or the version default covers the cases asked for now.
> 영향 도메인: pipeline, universe, chat_workspace, sl_version

## 1. Context

The composer chip let a person pick a thinking level for their questions, stored on their account. quvi answers a
question through several nodes (Orchestrator, query agent, label, compaction), and some deployments set a level on
every node for speed. A single level either overrode those tested settings or did nothing, and being on the account it
also leaked into the same account's API and MCP calls.

## 2. Decision

- Four fixed Effort Presets. A node config sets a thinking level per preset; an empty one follows the node's effort.
- A version switch turns presets on; a version default names the preset used when a request names none (PL-I15).
- Chat: the chip's pick belongs to the conversation, is sent with each question and kept with the conversation.
- API (`/nl2sql`, WebSocket) and MCP AskData take an `effortPreset` argument. A question the Orchestrator hands to the
  data surface runs on the turn's preset; a side question takes the Orchestrator's level for it.
- The personal adjustment refuses a thinking level, and a stored one never reaches an answer (UNI-I10).

## 3. Why

A level only means something per node, so operators define what each preset means for each node and test it on a
branch. Fixed names give chat, the API, MCP and later the test cases one vocabulary. Keeping the pick on the request
keeps a chat choice inside that conversation.

## 4. Consequences

- **`pipeline.md`** — PL-I15 and the Effort Preset term.
- **`universe.md`** — UNI-I10: no thinking level in the personal adjustment; UNI-C7: a node's preset level resolves
  before node wiring.
- **`chat_workspace.md`** — CW-I14: the chip's second group is the conversation's Effort Preset.
- **`sl_version.md`** — SV-I18: the switch and the default are version values.
- **`ui_glossary.md`** — the Effort Preset entry.

## Appendix

### Changelog
- **2026-11-19** — Written.
