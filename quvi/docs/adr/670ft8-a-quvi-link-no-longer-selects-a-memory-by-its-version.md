# 670ft8. A quvi link no longer selects a memory by its version — Decision Record

> Date: 2026-12-07
> Affects: `../spec/quvi_link.md` (§1, §3, I2, I12, I13, I13a, §5, §6) · `../spec/ui_glossary.md` (quvi 연결) · `../spec/ui_ux.md` (quvi 연결) · `server/src/modules/quvi/{QuviDocService,QuviLinkService}.ts` · `server/src/modules/webchat/ChatContextService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/controllers/{context,quvi-link-console,web-chat}.controller.ts` · `server/src/db/schema/quvi_link.ts` · `web/src/quvilink/` · `web/src/context/` · `web/src/chat/` · `web/src/mcp/`

## 0. Summary / TL;DR

A quvi link is a name and a base address. It no longer carries a quvi version, and the version no longer selects a
memory: a conversation without a setup carries the person's own pick (`user_context.doc_choice`) and the shared `common`
memory, and nothing else. The memory feature itself stays — shared and personal docs, their screens, a setup's picks,
the `common` doc. Only the automatic link-to-memory step goes. The `quvi_link.quvi_version` column stays in the DB,
unread, until a later migration drops it.

## 1. Context

- The memory was keyed on the quvi version: a link carried a version label and
  the shared doc with the same key rode along on every turn of its holder, as the default.
  [5qbm2x](5qbm2x-a-quvi-link-is-a-base-address-and-alchemist-is-gone.md) and
  the decision that a link is reached only through OAuth consent kept the version as the one optional field of
  the registration form.
- Since [qp0162](qp0162-a-conversation-picks-what-it-works-with.md) a conversation with a setup carries the docs it picked,
  and the link's version selects nothing there. The version's default applied only to a conversation without a setup,
  and to the person's one pick when none was made.
- The version label made the app guess which doc a quvi needs. The agent reads the quvi's own schema through the
  tools, and the header of every carried memory already says the schema wins where the two disagree.
- A link registered with no version, or with one no doc is named after, carried nothing and said so in a hint line
  ("no memory is registered for that version yet"); the admin list drew the same fact per link.

## 2. Decision

| # | Decision | Value | Evidence | Basis |
|---|---|---|---|---|
| 1 | The link's version | Gone: registration and edit take a name and a base address, on the admin screen, the new conversation's form and the MCP tab. Nothing writes the column | decided 2026-12-07 | A version label had no use but selecting a memory (§3) |
| 2 | The default memory | A turn without a setup carries the person's pick, or none; never a doc chosen by the link's version. The hint line no longer names a missing memory for a version | decided 2026-12-07 | The agent handles a quvi itself from its schema (§1) |
| 3 | What stays | Shared and personal docs and their screens and endpoints (a doc's key is still named by the request's `quviVersion` parameter and still allows the same characters), the `common` doc carried first in every turn, a setup's memory picks, `user_context.doc_choice` | decided 2026-12-07 | Only the automatic selection was asked to go |
| 4 | The admin list | A link row shows its name, address and when it was changed — no version, no "has a memory" mark | decided 2026-12-07 | There is nothing left to mark |
| 5 | The stored column | `quvi_link.quvi_version` is already nullable; it is neither written nor read, and no migration is generated. A later migration drops it once no slot of the release before runs | decided 2026-12-07 | A slot of the release before, overlapping during the deploy, still selects it (`deploy_runtime.md` I12) |

## 3. Alternatives

- **Keep the version as an optional label on the link, selecting nothing.** Rejected: it has no other use. Nothing
  reads it once it selects no memory, so the field would be one more thing to fill in and to explain on three screens.
- **Keep the default but only for a conversation without a setup.** Rejected: that is the guess this decision removes,
  and it would leave two ways a memory reaches a turn.
- **Drop the column in the same change.** Rejected: the slot of the release before still selects it while the deploy
  overlaps the two (`deploy_runtime.md` I12).

## 4. Consequences

- A conversation without a setup carries only the person's pick plus `common`. A person who never picked a memory and
  relied on the version default loses it; they pick the doc in 내 컨텍스트 관리, or a setup does.
- The shared docs whose names are quvi versions stay as they are and are picked like any other.
- The `quvi_link.quvi_version` column stays in the DB, unread, until a later migration drops it. During the deploy, a
  slot of the release before may still select the column and still carry the version's default for a link that has one.
