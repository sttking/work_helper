# fhzxrx. Setting tools are one pair per sidebar bundle, and Pipelines have their own — Decision Record

> Date: 2026-12-12
> Decision: The setting screens are read and changed by one tool pair per sidebar bundle — `ReadResources`/`EditResources`
>   (the former `GetSettings`/`EditSettings`), `ReadQuFeed`/`EditQuFeed` — and the Context bundle keeps one tool per
>   screen. Data work whose definition is large and whose runs pile up gets a pair of its own: `ReadPipelines`/
>   `EditPipelines`. Inside a pair, area, view, op and test work as before.
> Rejected: one pair for every setting area (ADR 8gqjgu §2.1, ADR 9rtxtt §2.3) — at 59 areas its read's description
>   reached the 4,000-byte cap, and before a Deferred tool is expanded the agent sees only its name and its group's
>   `when` line, so a question like "why did last night's Pipeline fail" never led to "settings"; a pair per screen —
>   the thirty near-twins ADR 8gqjgu already rejected; a pair per feature (one QuFeed read was proposed in ADR 8gqjgu)
>   — a feature is not a unit the person names, a bundle is.
> Relation: partially supersedes ADR 8gqjgu (§2.1) and ADR 9rtxtt (§2.3).
> 영향 도메인: quvibot, ui_ux, pipeline, conversation_trigger, notification, mcp_event, db_connection, mcp_client,
>   semantic_layer, agent

## 1. Context

ADR 8gqjgu put every setting area on one pair so that a new area added an adapter, not a tool, and ADR 9rtxtt made
a screen's records and buttons part of its area. Both held while the areas were a few. By December 2026 the pair
carried 59 areas: the Resources screens, QuFeed, Pipelines, and screens of the Context bundle (Agent wiring, Context,
Agent Test, Version, Semantic Layer fences, Prospector, Starter Questions) whose own tools already reached them.
`GetSettings`'s description was 3,867 bytes against a 4,000-byte column, and every new area's sentence pushed out
another's. The Deferred list shows a tool's name and its group's `when` line only, and "settings" named none of the
questions the areas answered — a run log, a failed load, a held notification.

## 2. Decision

1. **One pair per sidebar bundle.** A bundle is the screens one job needs together (UX-I12), so its questions are
   one family, and the agent picks the tool the way a person picks the menu. The Resources bundle and the setting
   screens outside any bundle are `ReadResources`/`EditResources`; QuFeed is `ReadQuFeed`/`EditQuFeed`.
2. **The Context bundle keeps a tool per screen**, as it has. A setting area of a Context-bundle screen moves into
   that screen's tool as a view or op, joining its write where it has one (UX-I5).
3. **Data work is its own pair** — a definition too large for an area's row and records that pile up like runs.
   Today that is `Pipeline`; the precedent is Code Mapping. The pair takes no `area`.
4. **Names.** A pair over a bundle or screen is `Read…`/`Edit…`; one item is `Get…`, a list `List…`.
5. **What stays.** Area, view, op and test inside a pair, one change per card, the approval step, the secret field
   and the unattended-turn gate are BOT-C43 as before. A card or Audit Log line under the old names keeps reading:
   an old `EditSettings` card goes to the pair that holds its area now, and the Audit Log keeps its old-name rules
   beside the new ones. A Tool Policy stored for an old name is carried to every new pair.

## 3. Why

ADR 8gqjgu's count argument still holds — two similar tools side by side are where the agent chooses wrong. What
changed is that one pair became a single name for unrelated questions. A bundle is the smallest unit that keeps the
pairs few (three, not thirty) while each name says what it answers. Pipelines leave their bundle because their
reads are a log, not a settings row, and their writes run work, not save values.

## 4. Consequences

- **`quvibot.md`** — BOT-C43 states the pair per bundle, the Context exception and the data-work pair.
- **`ui_ux.md`** — UX-I5's split names the pair per bundle.
- **`pipeline.md`** — DP-C1's QuviBot door is `ReadPipelines`/`EditPipelines`.
- **`mcp_server_forward.md`** — unchanged: the operator surface offers every QuviBot tool (MSF-C2), so it opens the
  same pairs, and a secret card opens as a QUVI page whichever pair raised it (MSF-C9).
- **`conversation_trigger.md`**, **`notification.md`**, **`mcp_event.md`** — their QuviBot door is the QuFeed pair.
- **`db_connection.md`**, **`mcp_client.md`**, **`semantic_layer.md`**, **`agent.md`** — they name the Resources pair.

## 5. Intended asymmetries / exceptions (optional)

- The areas of Context-bundle screens stay on `ReadResources`/`EditResources` until each moves into its screen's
  tool; the move is staged, not part of the rename (#10096).

## Appendix

### Changelog
- **2026-12-12** — Written. Design settled in #10084, tracked in #10096.
