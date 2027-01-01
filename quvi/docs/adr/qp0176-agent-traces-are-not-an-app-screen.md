# qp0176. Agent traces are not an app screen: 발화 이력 is gone, and control-plane reads them — Decision Record

> Date: 2026-09-30
> Affects: partly supersedes [qp0160](qp0160-no-history-page-for-the-person.md) §2 (3) · `../spec/web_auth.md` (I9) · `../spec/conversation_model.md` · `../spec/ui_glossary.md` · `server/src/controllers/history.controller.ts` · `server/src/console/{frame,island-pages}.ts` · `server/src/auth/security.config.ts` · `web/src/home/More.tsx` · `web/src/history/` (removed)

## 0. Summary / TL;DR

The admins' 발화 이력 screen is removed: the project → version → session tree, the feed, the user list and every
person's sessions. Every `/history` address is now a 302 to the chat, for everyone. The turn and session tables stay
exactly as they are. They are the trace, and control-plane reads it read-only (its qplay-trace skill).
Nothing else changes: a person keeps their own conversations in the chat, with its "사용한 도구"
([qp0169](qp0169-the-chat-unfolds-what-a-tool-did.md)).

## 1. Context

- 발화 이력 showed every person's questions, answers and tool calls across the company. That is how the company
  uses its agents, and whether they are used as intended. [qp0160](qp0160-no-history-page-for-the-person.md) took the
  person's own history page away and kept this view for the app's admins.
- **Who should see it (decided 2026-09-30).** It is not a view to open to anyone who holds the app's admin role; it is
  read at the level of the company's leadership. The app's admin role is an operator role for the boards, not that.
- Control-plane already governs the app: it deploys it and owns its database box, roles and backups. Reading the
  traces there puts them with the other governance reads, outside the product.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The screen | 발화 이력 is removed: the island, its routes and data endpoints, the rail and 더보기 entries | decided 2026-09-30 | §1 |
| (2) Old addresses | Every `/history` address (the landing and everything under it) is a 302 to `/webchat`, for everyone | decided 2026-09-30 | Links and bookmarks to it exist; the chat is where a person's own conversations are (qp0160) |
| (3) The data | The turn table (`workflow`), sessions and summaries are unchanged, and so is everything that writes them | — | They are the trace control-plane reads |
| (4) Where it is read | control-plane, read-only (its qplay-trace skill) | decided 2026-09-30 | §1 |
| (5) Indirect access | Not blocked: an operator with access to the app's box or database can still read the tables | decided 2026-09-30 | This removes a screen; it does not change who can reach the data |
| (6) The person's own view | Unchanged: the chat's conversation list and its "사용한 도구" | — | A person's own turns are theirs |

## 3. Alternatives

- **Keep the screen and narrow it to a new, smaller role.** The app would still carry a company-wide usage view, and
  the role list would be one more thing the app owns that is not the app's to decide.
- **Remove the tables too.** They are what makes the reading possible at all, and the app's own features (compact,
  `/resume`, the context read) need them.
- **Return 404 for the old addresses.** Old links would dead-end; the chat is a useful place to land.

## 4. Consequences

- No one reads the traces in the app any more, admins included; the reading is on control-plane.
- The app's repository methods that fed only this screen (the feed, the project/version summaries) have no caller
  from a screen now. They are left in place for this change.
- The trace the tables hold is a summary (question, final answer, tool name/target/success). Richer traces are a later
  change, decided with control-plane.
