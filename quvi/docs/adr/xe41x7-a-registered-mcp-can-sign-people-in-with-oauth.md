# xe41x7. A registered MCP can sign people in with OAuth — Decision Record

> ⚠️ **Partially superseded by ADR [ladkbz](ladkbz-a-registered-mcp-server-is-always-a-persons-own.md)** (2026-12-07) — §2 (2), "to a shared server as to their own", and the admin who removes a shared server: there is no shared server; every server with OAuth is the person's own, and a consent is still the person's, kept under `mcp:<number>`. The rest stands.

> Partly superseded 2026-10-22 by [kq4m7r](kq4m7r-an-oauth-mcp-can-name-its-own-client-and-context-management-is-three-tabs.md): §2.6 — a server with OAuth may name the client its operator made for the app, per server; the list on 내 컨텍스트 관리 is the MCP tab. The rest stands.
> Date: 2026-10-22
> Affects: `../spec/mcp_server.md`(I1·I2·I6·I8–I10) · `../spec/quvi_link.md`(I27·I30) · `../cp_share/deployment.md` · `server/src/modules/mcp/` · `server/src/modules/quvi/QuviOAuthService.ts` · `server/src/controllers/quvi-oauth.controller.ts` · `server/src/db/schema/mcp_server.ts` (migration 0067) · `web/src/mcp/McpServers.tsx`

## 0. Summary / TL;DR

A registered MCP server (`mcp_server.md`) takes a third way in beside "no key" and "a header key": **OAuth**. The MCP
authorization specification makes OAuth the standard way a remote MCP server signs a client in, and a registration that holds
one fixed header could not reach a server that offers nothing else. A person connects such a server once, on the server's own
consent screen, and the app relays their calls with their own access token — the consent machinery the quvi connections already
use, under a new upstream `mcp:<number>`. The app names itself to the server by the address of its own
client-metadata document when the server fetches those, and registers itself when it does not.

## 1. Context

- **Flow's MCP could not be registered** ([3xmrlr](3xmrlr-flow-is-called-with-each-persons-own-key.md) §1): it accepts only
  OAuth, and a registration holds one fixed header with no sign-in and nothing that renews a token that lasts an hour. Flow got a
  server of the app's own; every other OAuth-only service would need the same, one by one.
- **The consent machinery already exists and is not specific to what it was written for.** The in-house quvi and the quvi
  connections are consented to by `upstream` and the MCP address the consent is for: discovery of the
  authorization server from the address, PKCE, a callback checked against who started it, sealed access and refresh tokens, a
  renewal both slots take turns on.
- **The specification's order for a client to identify itself** (MCP authorization, 2025-11-25): a client made for it; else the
  client's own metadata document, named by its HTTPS address, when the authorization server says it fetches those; else dynamic
  registration; else the person types one in. Dynamic registration is kept "for compatibility" and a later draft marks it
  deprecated. The authorization server in front of the in-house quvi does not register anonymously and has the metadata-document
  support only as an experimental feature (#1335).

## 2. Decision

1. **A registration says how the server signs people in: no key, a header key, or OAuth** (decided 2026-10-22). OAuth and a key
   exclude each other: a call carries one credential, and with OAuth it is the person's own.
2. **Each person consents themselves, to a shared server as to their own.** The consent is the person's, kept under the upstream
   `mcp:<number>`; removing the server, or taking OAuth off it, ends everyone's consent for it.
3. **A server the person has not consented to is not in their turn.** It is not attached; the conversation is told, in one line,
   that it is not attached yet and the address where the person consents (as the in-house quvi is). A server that offers no
   authorization server to the app, or that could not be asked, is not attached either, and the line says which — without an
   address to open.
4. **The relay puts the person's token on each call, read at the call.** The turn token pins the server as it pins a keyed one;
   the sandbox never holds the access token, and a consent that has ended since the turn began refuses the call.
5. **The app identifies itself in the specification's order, minus the person typing one in** (decided 2026-10-22): a client made
   for the app (the in-house quvi only), then the address of its own client-metadata document when the server fetches
   those and the app's own address is HTTPS, then dynamic registration. This applies to the quvi connections as well as to the
   registered servers: they were already registering on every consent, and a server that fetches the document gets one client
   that does not pile up.
6. **A client made for the app is not asked for on the registration screens for now** (decided 2026-10-22). A server that
   registers no clients and fetches no metadata document cannot be signed in to yet. The path for that is the same as the
   in-house quvi's, by configuration, and is left for the first server that needs it.
7. **The existing consent page and callback serve all of it**, with `mcp:<number>` as a third kind of upstream. A person
   reaches it from the line in a conversation or from the list on 내 컨텍스트 관리, which shows whether they are connected and
   takes them back to the list afterwards.

## 3. Alternatives

- **Rename the consent machinery to a general OAuth client first.** It is the clean end state, but the rename touches the same
  files as the open one (#1334, 595 files) and changes nothing about behaviour; it is left to follow that change.
- **Only the metadata document, no dynamic registration.** Few authorization servers support it yet, so most servers would not
  be reachable; the specification keeps registration as the fallback for the same reason.
- **Attach the server and answer the call with "consent needed".** The model would see tools that fail until the person acts,
  and a server's tool list needs the token to be read at all. Not attaching and saying why is what the in-house quvi does.
- **A fixed client per server entered on the registration screen.** Needs a place for a secret and a rule for who may see it;
  nothing yet needs it (§2.6).

## 4. Consequences

- **The metadata document must be reachable from the authorization servers without a login**, at
  `<QPLAY_SERVER_URL>/quvi-oauth/client-metadata.json` over HTTPS. If the edge does not route the path, a server that fetches
  documents refuses the client and the consent fails (control-plane's to confirm; `../cp_share/deployment.md`).
- **A quvi connection whose authorization server advertises the metadata-document support now consents as that client instead of
  registering.** A grant made with a registered client keeps renewing with it.
- **Nothing in this was run against a real authorization server.** The tests use a simulated server for the metadata-document and
  registration paths; how a real server treats the app's document, its consent screens and its refresh-token lifetime are
  unverified, as the in-house quvi's are (#1336).
- **A server's access token is refreshed by the same renewal as a quvi's**, so a server that rotates refresh tokens is handled
  and one whose refresh token expires sends the person back to connect again.
- **A person who removes their own registration, or an admin who removes a shared one, ends the consents with it**; the tokens
  are not revoked at the server and end on their own.
