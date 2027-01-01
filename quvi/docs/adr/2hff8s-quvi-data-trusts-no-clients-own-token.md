# 2hff8s. quvi-data trusts no client product's own token — Decision Record

> Date: 2026-12-17
> Decision: quvi-data accepts only tokens its own authorization server gave after a person consented, and tokens of the issuer a deployment trusts. There is no door named for quvi-platform, no role, Custom Role or Universe read from a token, and no call that counts as "the person's own".
> Rejected: a platform-issuer setting that trusts one client product's signature and its claims — a standard MCP server has no such door; the roles in a token outlive a revocation until the token ends. A "person's own call" told from an agent's call by a missing `act` — no standard issuer marks that.
> 영향 도메인: mcp_server_forward, auth_and_roles, agent_custom_context, audit_log

## 1. Context

quvi-platform (quvi-agent) first reached quvi-data's `/mcp/data` with a token it signed itself, carrying the person's roles, Custom Roles and Universe and, for an agent's call, `act`. quvi-data trusted that issuer by a setting of its own (MSF-IA11) and read the person from the claims instead of its person tables. A call without `act` was a person's own call (MSF-IA12), which reached what an agent is held back from: off custom context, the Branch card, a table's schema override, the decisions on Starter Question candidates.

## 2. Decision

quvi-data is a standard MCP server. Its identity paths are its own OAuth (a person consents, MSF-IA1 to IA9) and a trusted external issuer (MSF-IA10). quvi-platform connects like any other MCP client: per person, by that standard flow. Roles, Custom Roles and the Universe are read from quvi-data's tables at every call. The token's client (`client_id`, else `azp`) is the only statement of which agent calls for the person; it is recorded as the Acting client of an Audit Log line and decides nothing.

The "person's own call" is gone. What it opened is open to every call, held by the person's role, the Tool Policy and the person's confirmation: off Memory and Skills are listed with whether they are on, `switchBranch` raises its card, `EditTable` takes a schema and database override, `EditStarterQuestions` takes the candidate decisions.

## 3. Why

A claim in a token is true until the token ends, so a role taken away stays in force that long; a server that reads the person at each call has no such window. A door named for one client product makes the server that product's, and behavior that differs by who calls makes the server something other than what MCP promises — the same call from Claude Code must do the same. Screens a Quvi App draws call the tools an agent calls (the app-only tools are gone), so a restriction told by "a person calls" has no honest signal to stand on.

## 4. Consequences

- **`mcp_server_forward.md`** — MSF-IA11 and MSF-IA12 are retired; MSF-I9 now says that a Branch is picked by a prompt or by the person's accepted answer to the card; MSF-IA10 stays the only external-token rule.
- **`auth_and_roles.md`** — AR-A9 is retired: every person is judged from the person tables.
- **`agent_custom_context.md`** — ACC-C20 is retired; ACC-C4 and ACC-I17 let the agent list and edit off items.
- **`audit_log.md`** — AU-C7's Acting client is the client a token names, not an `act` claim.

## 5. Intended asymmetries / exceptions

An agent that holds the person's token can now do what only a screen could: choose a table's schema, decide a Starter Question candidate. The card the person must confirm and the person's role are what stop a wrong call, as for any other write.

## Appendix

### Changelog
- **2026-12-17** — Written (#10938).
