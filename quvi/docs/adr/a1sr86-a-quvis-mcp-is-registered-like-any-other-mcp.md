# a1sr86. A quvi's MCP is registered like any other MCP — Decision Record

> ⚠️ **Partially superseded by ADR [ladkbz](ladkbz-a-registered-mcp-server-is-always-a-persons-own.md)** (2026-12-07) — §2 (6), the data: the shared servers migration `0182` registered (the quvi servers of a shared link) are deleted with their consents, and there is no shared registered server any more — a person who uses a quvi registers its surfaces themselves, like any MCP. What stands: a quvi's surfaces are ordinary registered servers, one OAuth consent each.

> Date: 2026-12-07
> Affects: `../spec/quvi_link.md` · `../spec/mcp_server.md` · `../spec/console_chat.md` (I40, I45) · `../spec/ui_ux.md` · `../spec/ui_glossary.md` · `../spec/claude_agent_harness.md` · `../spec/conversation_model.md` · `../spec/web_auth.md` · `../handover.md` · `server/src/modules/quvi/{QuviLinkService,QuviRelayService,QuviOAuthService}.ts` · `server/src/modules/webchat/{ChatSetupService,ChatContextService,chat-setup}.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/mcp/McpServerService.ts` · `server/drizzle/0182_quvi_links_to_registered_mcp.sql` · `web/src/chat/{setup,composer}.tsx` · `web/src/mcp/McpTab.tsx`

## 0. Summary / TL;DR

A quvi's two MCP surfaces — 큐비봇 and NL2SQL — are each an ordinary registered MCP server (`mcp_server.md`): registered with OAuth at the
surface's own address, picked as `mcp:<id>` in a conversation's setup, connected with the person's own consent to that
server. The "quvi link" as an entity that turns one base address into two surfaces, with one consent for both, is gone:
no `QuviLinkService` assembly of a turn's servers, no `/mcp-relay/link/…` relay, no `link:<id>` consent, no personal quvi
registration, no "quvi" kind in the register dialog, no quvi item on the composer's status line, and no code that knows
an address is a quvi's. What remains of the `quvi_link` table is the quvi UI 점검 registration — a shared row that holds the
UI check key and the account purposes for the browser session door ([6z758r](6z758r-anyones-agent-takes-a-quvi-browser-session-as-any-account-with-a-key-only-the-app-holds.md)).

## 1. Context

- A quvi link was the one place where the app special-cased a vendor's MCP: one base address fanned out into two fixed
  surfaces with fixed paths and fixed server names (`quvi-bot`, `quvi-nl2sql`), assembled by its own service, relayed by its own
  route with its own pins on the turn token, consented to under its own upstream (`link:<id>`), picked as `quvi:<id>`, drawn
  by its own row in the setup panel, its own kind in the register dialog, its own item on the composer's status line, and
  — for a person's own — its own registration screen. Registered MCP servers ([6tq0mz](6tq0mz-what-was-in-the-repository-is-context-data-registered-mcp-and-skills-from-a-conversation.md),
  [xe41x7](xe41x7-a-registered-mcp-can-sign-people-in-with-oauth.md)) already do all of it for any other remote MCP, OAuth included.
- Measured 2026-12-07 against `https://test.daquv.com`:
  - quvi's own `McpOAuthServer.acceptsResource` accepts a token only for the surface's own address, for the legacy `/mcp`
    alias (the bot's), or for the deployment's base address (every surface).
  - `/.well-known/oauth-protected-resource/mcp/quvibot` advertises the resource `https://test.daquv.com/mcp/quvibot`, and
    `/.well-known/oauth-protected-resource/mcp/data` the resource `https://test.daquv.com/mcp/data`.
  So a surface registered at its own address is a resource of its own, and a token consented to for it is valid on that
  surface (q-play already asks the protected resource's own `resource` value, `QuviOAuthHttpClient`).
- An earlier decision chose one consent for the deployment's
  base address so that one press opened both surfaces. That was the reason for the special entity.

## 2. Decision

| # | Decision | Value | Evidence | Basis |
|---|---|---|---|---|
| 1 | What a quvi's MCP is | Each surface is an ordinary registered server (`mcp_server`, `oauth = true`): the bot at `<base>/mcp/quvibot`, the data surface at `<base>/mcp/data` — the protected resource's address (§1). Registered, picked, connected and relayed as any other; no q-play code special-cases a quvi's MCP | decided 2026-12-07 | One kind of MCP entity, not one plus a vendor's |
| 2 | The consent | One per registered server, so two for a quvi's two surfaces; kept under `mcp:<id>`. Each token is valid on its own surface | decided 2026-12-07 | The measurements of §1 |
| 3 | What leaves | The link's server assembly, its relay routes and pins, the `link:<id>` consent upstream, the setup pick `quvi:<id>` (and the old `quvi`), the personal quvi link, the register dialog's quvi kind, the quvi row of the setup panel, the quvi item of the composer's status line, the fixed server names and their `quvi-` name reservation | decided 2026-12-07 | Follows from (1) |
| 4 | What stays | The internal quvi (`internal-quvi`, its key, its consent, its relay, the report); mcp-fuse and 회사 DB's consent; registered servers' OAuth; the memory docs. The `quvi_link` table keeps its shared rows as the quvi UI 점검 registration (name · base address · UI check key · account purposes), edited on 공용 컨텍스트 관리 | decided 2026-12-07 | They are not a quvi's MCP as a link |
| 5 | The quvi UI tools | Attach to a conversation whose setup picked the quvi repository (or has no setup) while a UI 점검 registration has a key — [yovfbw](yovfbw-the-quvi-ui-tools-go-to-conversations-that-picked-the-quvi-repository.md) | decided 2026-12-07 | It was a separate decision, folded into this change |
| 6 | The data | A migration (`0182`) registers the two servers of each existing link — shared ones shared, a personal link's as the owner's personal servers — named `quvibot-<label>` and `quvidata-<label>` (the first DNS label of the base address's host, lowercase `a-z0-9-`; an IPv4 host whole, its dots as `-`), skipping a name already taken and a link with no label; and rewrites the stored setups that picked a link to pick its two servers (§4) | decided 2026-12-07 / arbitrary: the names | A registered server's name is lowercase ASCII (it is in a tool's name `mcp__<name>__<tool>`); the host is what tells two quvis apart |
| 7 | The tables | Nothing is dropped or renamed: the rows with an owner, `quvi_link_account`, `user_context.quvi_link_id` and `quvi_user_id`, and the `link:` rows of `quvi_oauth_grant` stay, unread, until a later migration (`deploy_runtime.md` I12) | decided 2026-12-07 | A slot of the release before still selects them during the deploy |

## 3. Alternatives

- **Keep the link as one entity with one consent.** Rejected: it keeps a vendor's MCP special-cased in the app — an entity,
  a service, a relay, a consent upstream, a setup pick, a screen row and a status item that nothing else shares — to save
  one press.
- **A registered server's "OAuth resource" override, so that two registrations share one consent** (the base address as the
  resource, the way the link did it). Rejected for now: a general feature that nobody but a quvi would use, and it ties
  one consent to two servers again. It can come later if the second press is a cost people feel.
- **Register one server for the base address.** Rejected: a registered server is one MCP endpoint; the base address is not
  one (quvi answers MCP at the two surface paths).

## 4. Consequences

- **Two consents.** A person connects the bot and the data surface each, once; everyone who had consented to a link
  consents again (their `link:` grants are no longer read). A surface with no consent is simply not attached, and says so as any
  registered server does.
- **A turn that began on the slot of the release before** carries a token pinned for a link; the new slot has no
  `/mcp-relay/link/…` route, so its MCP calls are refused (the path is gone — a 404, not the 401 a pin that did not match
  gave) until that turn ends. A turn token lives for one turn.
- **The tools have other names.** The servers are `quvibot-<label>` and `quvidata-<label>`, so a tool is
  `mcp__quvibot-test__…`, not `mcp__quvi-bot__…`; quvi's own guidance and a slash command such as `/mcp__quvi-bot__branch`
  name the old server, and a conversation reads the names off its tool list and the hint line. The `quvi-` prefix and the name
  `quvi` are no longer reserved; the app's own `internal-quvi`, `quvi-session` and `quvi-ui` still are.
- **A quvi without an authorization server cannot be registered with OAuth** (a registered OAuth server needs one), and a
  v3.0 quvi has no authorization server and no `/mcp/quvibot` path (its bot answers on `/mcp` only, [5qbm2x](5qbm2x-a-quvi-link-is-a-base-address-and-alchemist-is-gone.md)).
  Such a quvi is reached only as a keyless or keyed registered server, and only if it accepts that.
- **A base address is typed in two places** when a quvi has both a UI 점검 registration and its MCP servers: the registration on
  공용 컨텍스트 관리 and the two servers on the MCP list.
- **Stored setups.** A `quvi:<id>` or `quvi` entry a setup still holds is ignored by the turn and the status line, left out of
  what the setup panel draws, and refused by a save that names it. The migration rewrote the setups it could — the four
  places a setup is stored (`chat_session.setup`, `conversation_trigger.setup`, `user_context.setup_default` and
  `setup_presets`) — replacing a `quvi:<id>` (and the old `quvi`, read as the person's own link) with the link's two server
  numbers, in its place and once, when both servers exist with the address the migration gives them and are the person's to
  see; anything else is left, and people pick the servers again. A link whose label came out empty (an IPv6 host), or
  whose label another link already took (two quvis of one first label — the shared one and the lower id win, and the migration's
  inserts skip the rest), gets no servers and keeps its stale entry. The rewrite runs in an inner block that only warns and
  rolls itself back when it fails, so the servers are registered either way.
- **Left in the tables, unread, until a later migration:** `quvi_link` rows with an `owner_email`, `quvi_link_account`,
  `user_context.quvi_link_id` / `quvi_user_id`, `quvi_link`'s path and key columns, and the `link:` consents. A later migration
  deletes them once no deployed release selects them.
- **The relay's quvi internals stay.** `QuviRelayService` keeps the internal quvi's relay and the shared frame the registered servers
  ride on; only the link's route and its pin are gone.
