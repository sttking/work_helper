# qr3nm9. quring is the name of quvi-agent and quvi-web together, and it is no MCP server — Decision Record

⚠️ **Partially superseded by ADR [m2lzjm](m2lzjm-another-quring-is-operated-through-its-own-mcp-server-each-write-confirmed-on-the-callers-card.md)** (2026-12-26) — "quring is no MCP server" in §2 and §3 no longer holds: quring offers its own tools at `/mcp/quring`. The name, the table and permission prefixes, the removal of `/mcp/platform` and quring's role as quvi-data's authorization server stand.

> Date: 2026-12-19
> Decision: The part of the product that quvi-agent and quvi-web make is named `quring`, not "platform" — its tables are `quring_*` beside quvi-data's `quvi_*`, its permissions are `quring.*`. quring is not an MCP server: the `/mcp/platform` surface is removed, and what stays is its role as the authorization server of the MCP server quvi-data.
> Rejected: renaming the tables with a rename changeset — only two test databases ever held `quvi_platform_*`, both are to be dropped and applied again, so the first version of the chain is written with the new names; keeping `/mcp/platform` — outside systems reading the Audit Log through it is a door nobody asked for, and the surface made a registered server at the same host look like quring's own address; naming the tables `quvi_quring_*` — the prefix must tell quvi-data's tables from quring's.
> 영향 도메인: platform_identity (now `quring_identity`) · platform_trigger (now `quring_trigger`) · audit_log · deployment · ui_ux · ui_glossary

## 1. Context

"platform" was a working name for what quvi-agent and quvi-web make: sign-in, roles and Groups, conversations, Quvi Apps, Conversation Triggers. It was also a generic word, so a table `quvi_platform_session` and a quvi-data table `quvi_session` read as one product's two halves, and `quvi_*` no longer told whose table it was. The same name stood on the MCP surface `/mcp/platform`, which carried the Audit Log to outside systems with a person's token, and a registration check refused any address of the platform's own host, which stopped a deployment that serves quring and quvi-data under one domain from registering quvi-data.

## 2. Decision

- The name is `quring`. Tables and indexes are `quring_*` (`quvi_*` stays quvi-data's), permissions `quring.*`, the compose file `docker-compose.quring.yml` with project name `quring`, the specs `quring_identity.md` and `quring_trigger.md`, class names `Quring*`.
- quring is no MCP server: the `/mcp/platform` surface, its protected resource document and the Audit Log export tool made for it are removed. The access token's audience, quring as the authorization server of quvi-data's MCP server, and the Audit Log tool inside a conversation stay. No other way for an outside system to take the Audit Log is made here.
- An MCP server at quring's own host is registered like any other; loopback and link-local addresses stay refused.
- The agent chain's first version is edited in place: only two test databases hold the old names and both are dropped and applied again.
- The module names (`quvi-agent`, `quvi-web`) and the environment prefix (`QUVI_AGENT_*`) are not renamed here.

## 3. Why

A rename changeset stacked on a chain nobody has deployed to production would be kept for ever for two databases that will be emptied. The table prefix is the only thing that tells the two halves apart on one schema, so it carries the product name. A surface that exists for a reader nobody has named, and that makes the product's own address special, costs more than it gives.

## 4. Consequences

- **`quring_identity.md`** — PID-C6 is removed (its number stays empty); PID-I18 forbids loopback and link-local addresses only.
- **`audit_log.md`** — AU-C17 is removed (its number stays empty); the platform's Audit Log is read in a conversation (AU-C14).
- **`deployment.md`** — DEP-D20 forwards no MCP surface and no protected resource document.
- **`ui_glossary.md`** — `quring` is a product word.

## Appendix

### Changelog
- **2026-12-19** — Written.
