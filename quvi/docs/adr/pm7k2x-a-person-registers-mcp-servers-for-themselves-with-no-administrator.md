# pm7k2x. A person registers MCP Servers for themselves with no administrator — Decision Record

> Date: 2026-12-31
> Decision: anybody signed in registers an MCP Server for themselves in a conversation, with a key typed on the card or a sign-in at the server. It is attached only to their own turns in conversations they made. Every connection to it goes only to an address that was judged for that connection.
> Rejected: giving everybody the Permission to register servers for everybody — one person's service would be in all conversations; keeping it in the registry, limited to a Group of one — the registry's readers (Apps, triggers, screens) would each have to know the exception; an OAuth client for GitHub in the deployment — it needs an administrator, which is what this removes
> 영향 도메인: mcp_server, quring_identity, orchestrator_adapter, audit_log

## 1. Context

quring had one list of MCP Servers, registered by a holder of a Permission and attached to everybody's conversations. A person who wanted GitHub's official server in their own conversations could not have it without an administrator, and then everybody had it. quring's predecessor kept servers per person (ADR ladkbz); its spec was still here, with no code behind it.

GitHub's authorization server lists no registration endpoint and takes no client metadata document, so quring cannot join it as a client by itself.

## 2. Decision

- Own servers are a list of their own. No read of the registry returns one, so what stands outside a conversation cannot meet one.
- A turn meets an own server when its owner opened the turn and made the conversation. Both places that build a turn's servers — the self-run loop, and the relay Claude Code and Codex go through — take the same list and leave it out by the same rule.
- The name stands as `my_<name>`, which no registered server can have, and its tools always carry it.
- Connections are made to the very address that was judged. Internal addresses are closed unless a System Admin opens them.
- A server that lets an unknown client join is signed in to; every other one takes a key, sent as a bearer token.
- A tool that does not declare itself read-only asks its owner before each call.
- It is on by default. A System Admin turns it off or names the hosts, and a Group turns it off for its members.

## 3. Why

For GitHub three ways were weighed. A personal access token needs only its owner. The device flow is easier to go through but still needs a client id, so an administrator would make a GitHub App first. A client in the deployment gives the best sign-in and needs the same administrator. The token is the only one that answers the need; the other two can be added later beside it, as a pre-registered client for that address.

Judging the address at registration only, as the registry does, is enough where a trusted person names it. Where anybody does, a name that turns to an internal address after registration makes quring a way into the network. Connecting by a socket quring opened to the judged address closes that, and the path for sending a request over a socket already existed for servers reached through a PC.

Not attaching an own server to other participants' turns, rather than refusing the calls there, keeps its tool names and instructions out of a turn whose person never chose it.

## 4. Consequences

- **`mcp_server.md`** — rewritten: it held the predecessor's rules. MSV-I6 stays; MSV-I17 to MSV-I23, MSV-A7 and MSV-A8 are new; the other old cards are gone and their numbers are not used again.
- **`quring_identity.md`** — PID-I18 and PID-A4 say they are about servers for everybody; PID-I43 gets the feature `PERSONAL_MCP_SERVERS`.
- **`orchestrator_adapter.md`** — AGH-I29 says own servers are attached beside the registered ones.
- **`audit_log.md`** — AU-C11 names both kinds.

## 5. Intended asymmetries / exceptions

- A registered server's consent link goes straight to its authorization server; an own server's stops at a page that names the host.
- The setting that turns certificate verification off for internal servers does not reach own servers, even at internal addresses.

## Appendix

### Changelog
- **2026-12-31** — Written.
