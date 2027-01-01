# ladkbz. A registered MCP server is always a person's own — Decision Record

> Date: 2026-12-07
> Affects: `../spec/mcp_server.md` · `../spec/ui_ux.md` · `../spec/ui_glossary.md` · `../spec/console_chat.md` (I40, I45) · `../spec/claude_agent_harness.md` · `../spec/quvi_link.md` · `../spec/web_auth.md` · `../handover.md` · `server/src/modules/mcp/McpServerService.ts` · `server/src/db/schema/mcp_server.ts` · `server/src/controllers/{context,quvi-link-console}.controller.ts` · `web/src/mcp/` · `web/src/quvilink/` · `server/drizzle/0183_mcp_server_name_per_owner.sql` · `server/drizzle/0184_delete_shared_mcp_servers.sql`

## 0. Summary / TL;DR

A registered MCP server (`mcp_server.md`) is always a person's own. There is no admin-registered shared server, no shared
list, no admin screen section for them, and the app seeds nothing: a person who wants a quvi's MCP registers it themselves on
내 컨텍스트 관리 like any other MCP — two OAuth servers if they want both surfaces — and consents to each. A name is one server
**per person**, no longer across the app, so two people can both register `quvibot-test`. The four shared quvi servers migration
`0182` registered are deleted with the consents given to them.

## 1. Context

- ADR [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md) made a quvi's two MCP surfaces ordinary registered servers,
  and migration `0182` registered the two of each shared quvi link as **shared** servers. A shared server was one an admin
  registered and everyone saw, but whose OAuth consent was still each person's own (ADR
  [xe41x7](xe41x7-a-registered-mcp-can-sign-people-in-with-oauth.md) §2 (2)). Sharing a registration therefore shared an address and
  a name, and nothing a person's turn depended on: the credential was the person's.
- The decision (the CTO, 2026-12-07): "There is no need for a shared MCP — OAuth is each person's own anyway. quvi is just one MCP
  among the others; nothing is special except the internal quvi. Do not move the four quvi servers to personal registrations,
  and do not keep quvi as a default of any kind."
- Measured in prod, 2026-12-07: `mcp_server` holds exactly four rows, all shared (`owner_email` null), all `oauth = true`, all
  created by migration `0182` — `quvibot-test`, `quvidata-test`, `quvibot-demo`, `quvidata-demo`. No keyed (header-key) server is
  registered anywhere. `quvi_oauth_grant` holds two rows each for `mcp:3` and `mcp:4` and none for `mcp:1` or `mcp:2`.
- Names were one namespace across shared and personal (ADR [6tq0mz](6tq0mz-what-was-in-the-repository-is-context-data-registered-mcp-and-skills-from-a-conversation.md) §2 (7)),
  enforced by a global unique constraint on `mcp_server.name`. With every server personal that constraint would stop two people
  registering the same name.

## 2. Decision

| # | Decision | Value | Evidence | Basis |
|---|---|---|---|---|
| 1 | Who a registered server belongs to | Always the person who registered it; `owner_email` is set on every new row and is the only reader. There is no shared server, no admin endpoint that registers, edits, lists or removes one, and the admin screen 공용 컨텍스트 관리 holds no MCP section (it keeps the quvi UI 점검 registrations, the shared memory, the shared skills and the app prompts) | decided 2026-12-07 | The context |
| 2 | The app seeds nothing | No default registration of any kind, a quvi's included. The internal quvi, mcp-fuse and 회사 DB, filebox and the other servers the app provides are unchanged | decided 2026-12-07 | The context |
| 3 | A name | Unique per person: a unique index on `(coalesce(owner_email, ''), name)`. A person cannot register a name twice, two people can each register it; the app's own server names (`McpServerService.RESERVED`) stay reserved for everyone | decided 2026-12-07 | A turn attaches only its speaker's servers, so a name is unique inside a turn |
| 4 | What does not change | A person's own server with OAuth (a consent each, the client made for the app entered by hand, a scope), with a header key (relayed by the app, never in the sandbox), or keyless; a registration is not edited — removed and registered again; the through-the-PC rules for an address that is not public | | |
| 5 | The data | Migration `0183` replaces the global unique constraint with the index; migration `0184` deletes the shared servers (`owner_email IS NULL`) and, for each, its `quvi_oauth_grant` and `quvi_oauth_lost` rows (`upstream = 'mcp:<id>'`). No table or column is dropped, so the slot of the release before still selects and inserts during the deploy (`deploy_runtime.md` I12) | decided 2026-12-07 | `server/drizzle/` |
| 6 | Stored setups | Not rewritten. A setup entry `mcp:<id>` of a server that is gone or is not the person's is ignored by a turn, by the status line and by the relay, and dropped from the panel; a deleted number is never given to another server (a serial) | The way a stale `quvi` / `quvi:<id>` entry is handled (ADR a1sr86) | `ChatSetupService.pickable` |

## 3. Alternatives

- **Keep shared servers for keyed ones.** Rejected: no keyed server exists anywhere (measured), and a team's key, if one is ever
  needed, is the app's business — as the Flow, 경리나라 and docmill keys are — not a registration an admin shares through a
  list.
- **Keep the four quvi servers as app-provided defaults.** Rejected: quvi is not special; the in-house quvi is the one the app
  provides, and a quvi's MCP surfaces are one MCP among the others.
- **Move the four quvi servers to each person's list.** Rejected: it seeds a registration for people who may never use it, and
  the consents they hold are for the old shared rows. A person registers what they use.
- **Keep the global name constraint.** Rejected: with every server personal, two people could not both register
  `quvibot-test`; the name's only job is to be a server's name inside one person's turn.
- **A plain unique on `(owner_email, name)`.** It does not say what the index does: nulls differ in a unique, so two rows with no
  owner could share a name. The expression keeps a leftover row with no owner unique by name as well, at no cost.

## 4. Consequences

- **The four quvi servers and their consents are deleted.** Each person who uses a quvi registers its surfaces themselves
  (`<base>/mcp/quvibot`, `<base>/mcp/data`, OAuth) and consents again. Stored setups that picked `mcp:1`–`mcp:4` pick nothing
  of them any more.
- **A shared header key can no longer be given to many people through one registration.** Each person registers the server with
  their own key.
- **Names are per person.** Anything that assumed a registered name was unique across the app is per person: the turn's config,
  `mcp__<name>__…` tool names, the status line and a relay token's pin by number are all read for one speaker, so they stay
  unique inside a turn.
- **`owner_email` null is no longer used.** The column stays (nothing is dropped); no path writes it, and no path reads a row
  without an owner.
- **The admin MCP section is gone.** A browser tab opened before the deploy that posts to a removed admin endpoint
  (`/admin/gateway/quvi-link/mcp…`) gets a 404; reloading draws the new screens. The person's list (`GET /context/mcp`) answers
  one list, `servers`, instead of `mine` and `shared`.
- **The row has no source.** The MCP tab no longer says where a row comes from (앱 제공 · 내가 등록 · 공용) and has no filter by it.
