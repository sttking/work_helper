# sc7o2k. A registered MCP server's scopes are the server's own words — Decision Record

> Date: 2026-12-19
> Decision: quring asks nothing of the form of the scopes a registered MCP server declares. A scope goes to the server unchanged in the token quring mints; quring names the Permission it opens under the server's registered name (`<name>.<subject>.<action>` when the scope already is that, else `<name>.scope.<the scope as lowercase letters, digits and '-'>`).
> Rejected: (a) making the server declare `<registered name>.<subject>.<action>` — the name is chosen by the person registering, after the server has answered, so no server can know it, and every MCP server would have to follow one client's private scope grammar; (c) a switch or an exemption for quvi-data — quvi-data is an ordinary MCP server that trusts quring as its authorization server.
> 영향 도메인: quring_identity

## 1. Context

PID-I36 refused a registration when a scope the server declared (`scopes_supported`, RFC 9728) was not `<registered name>.<subject>.<action>`, because each scope becomes a Permission an Access Admin gives to a Custom Role, and a Permission's first word is the component that declares it. quvi-data, when it trusts an issuer, declares its surface name (`quvi-data`) as the one scope — the name of a client scope that issuers which separate audiences by scope (Keycloak) read. Registered at test.daquv.com, quvi-data was refused: its scope has no registered name in it, and it cannot have, since the name is typed by the person after the server has answered.

## 2. Decision

`scopes_supported` is a list of OAuth scope values, which the standard leaves to the server; a client takes them as they are. quring is such a client and the authorization server of the servers that trust it, and it is also where Permissions live, so the mapping between the two is quring's: it names the Permission from the registered name and the scope, and sends the scope back in the token as it was declared. A scope is refused only when it cannot be a scope token (a space, a quote, a backslash, a character outside ASCII, more than 100 characters) or when it cannot name a Permission of its own (two scopes of one server make one name). Nothing is written for any one server; quvi-data's metadata is unchanged, so deployments that use it with Keycloak (`scopes_supported: ["quvi-data"]`) are untouched.

## 3. Why

The circle — the server must know a name that exists only after it has spoken — is cut by moving the name to the side that has it. A rule that every server follows one client's grammar stops being an MCP server's duty and becomes quring's private protocol; the alternative of quvi-data announcing a form it cannot know would need a switch for quvi-data alone. The cost is a plainer Permission name for scopes not written in quring's form (`quvi.scope.quvi-data`), which an Access Admin reads once.

## 4. Consequences

- **`quring_identity.md`** — PID-I14 and PID-I36 (row 5 and the rule on what a scope is).
- A server registered before this change under the old form keeps its Permission names: such a scope is still `<name>.<subject>.<action>`.

## Appendix

### Changelog
- **2026-12-19** — Written.
