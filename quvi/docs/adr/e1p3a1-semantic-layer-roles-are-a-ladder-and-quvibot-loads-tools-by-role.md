# e1p3a1. Semantic Layer roles are a ladder, and QuviBot works for everyone who curates a Universe, loading only the tools their roles allow — Decision Record

> Date: 2026-11-06
> Decision: Semantic Layer Editor < Approver < Maintainer is a ladder; a person holds one level, and a higher level does everything below it. QuviBot takes natural language from Universe Admin, System Admin, any Semantic Layer level and Auditor, and loads only the tools those roles allow — a tool not loaded has neither definition nor handler. Someone who cannot write a definition gets its Suggest tool in its place. Auditor reads and leaves words (comments, Questions, Suggestions) but changes nothing.
> Rejected: keep roles unordered and grant Editor + Maintainer together — every Maintainer needs two grants, and a Maintainer without Editor holds a dead "put my own change in" right; Approver independent of Editor (Maintainer ⊇ Editor only) — the single-choice grant needs a total order; keep natural language for operators and filter nothing — the console stays closed to the people whose work it is; filter the catalog with an unlisted tool defaulting to "everyone" — forgetting one tool leaks a write.
> 영향 도메인: auth_and_roles · quvibot · tui · suggestion · issue · voc · mcp_server_forward · ui_glossary

## 1. Context

Roles were bundles without order (ADR a9l6pt, k3mw7q). In practice the Semantic Layer roles were always granted
together: the grade upgrade gave the old admin Editor + Maintainer, and a Maintainer's defining right, "my own
change goes in without a second person", is meaningless without the Editor role that opens a Branch and a Pull
Request. Granting two rows for one intent was the friction operators reported on the Users screen.

QuviBot handles nearly every admin task except users, resources and settings, yet natural language was open only
to Universe Admin and System Admin. The reason was written into the console: filtering the tool catalog by role
leaks a write the moment one tool is missed, so entry was closed instead. Meanwhile the screens a Semantic Layer
Editor works in (Document, Agent Test, Trace, Suggestions, Column Labels) were gated to the operator floor even
though their writes already required Editor — a Universe Admin could open them and be refused, an Editor could not
open them at all.

## 2. Decision

- **Semantic Layer roles are a ladder.** Editor < Approver < Maintainer. Every decision reads the held roles
  expanded down the ladder; what is stored and shown is what was granted. A grant carries at most one level
  (screen, roster sheet, Signup Code); an IdP and an operator may set different levels, and the higher counts.
  Administrative roles (System Admin, Access Admin, Universe Admin, Auditor) stay unordered and are combined freely.
- **Two named groups replace the repeated lists.** *Curators* — System Admin, Universe Admin, any Semantic Layer
  level — change a Universe's operating state (run tests, judge Suggestions, handle Issues, edit Column Labels).
  *Curation readers* add Auditor. Version writes still require Editor, even for a Universe Admin.
- **QuviBot works for curation readers.** Each tool states who it is for; the factory that assembles every QuviBot
  surface (console, MCP, triggers, Suggestion apply) loads only those, so a tool not loaded has neither definition nor
  handler. An unlisted tool counts as a change (curators only), so a forgotten entry drops a tool from Auditor
  instead of leaking a write. A definition write the person may not make is replaced by its Suggest tool, which
  leaves a Suggestion with QuviBot as its source.
- **Auditor reads everything a curator reads and leaves words.** Comments and Questions on Issues, and Suggestions;
  it judges nothing and runs nothing.
- **The screens follow the same groups**: their door and the API they call are one line, and state-changing handles
  are shown only to curators (Version writes only to Semantic Layer levels).

## 3. Why

The objection to a ladder was that approving and editing are not above and below each other, so a reviewer who never
edits must stay possible. No deployment asked for one, and the cost of keeping it was paid by every Maintainer. The
proposer/approver split never depended on unordered roles: one cannot approve one's own Pull Request (SV-I13)
whatever one holds.

The objection to role-filtered catalogs was the leak on omission. Inverting the default removes it: what is listed
for Auditor is an explicit read list, and every unlisted or unknown tool is treated as a change. The write services
keep their own checks (Version write guard, Issue and Suggestion gates), so a filter mistake still meets the server.

## 4. Consequences

- **`auth_and_roles.md`** — AR-I1 (roles, ladder, groups), AR-I25 (one level per grant), AR-C5 (screens and their
  APIs), AR-C13 (the MCP management plane floor), AR-A6 (reading others' turns).
- **`quvibot.md`** — BOT-I13 (tools follow the person's roles); the open question on opening natural language closes.
- **`tui.md`** — TUI-I6-S row 1 covers curation readers.
- **`suggestion.md`** — SG-I11 (readers list, curators judge), QuviBot as a Source.
- **`issue.md`** / **`voc.md`** — ISS-A5 (Auditor reads, comments, opens Questions; handles nothing).
- **`mcp_server_forward.md`** — MSF-I5b's floor is the QuviBot floor.
- **`ui_glossary.md`** — role entries.

## Appendix

### Changelog
- **2026-11-06** — Written.
