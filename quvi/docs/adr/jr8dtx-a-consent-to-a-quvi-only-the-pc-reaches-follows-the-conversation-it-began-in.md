# jr8dtx. A consent to a quvi only the PC reaches follows the conversation it began in — Decision Record

> ⚠️ **Partially superseded by ADR [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md)** (2026-12-07) — the upstream of a quvi's consent: `link:<n>` is gone; a quvi's surfaces are consented to under `mcp:<n>`, and a consent only the PC reaches follows its conversation the same way.

> Date: 2026-11-28
> Affects: `../spec/quvi_link.md` (I27) · `../spec/mcp_server.md` · `server/src/controllers/quvi-oauth.controller.ts` · `server/src/modules/quvi/QuviOAuthService.ts` · `server/src/modules/quvi/QuviOAuthHttpClient.ts` · `server/src/modules/quvi/credentialOverPc.ts`

## 0. Summary / TL;DR

A person consents to a quvi (or a registered MCP server) at a page of q-play's, and q-play redeems the code and later renews the
token with calls of its own. For a quvi at an address only the person's PC reaches, those calls now go through the PC, under
the switch of the conversation whose link the person pressed. The link names the conversation; each request is routed by its own
address.

## 1. Context

- An earlier decision, and then ADR 1ly3tk, routed the question "does it have an authorization server" through the PC. A quvi that answers yes
  still could not be consented to: the code exchange at the callback and the renewal were this server's own calls, to an address
  it cannot reach (domain1).
- The consent page is a browser request with no conversation. The PC 경유 네트워크 is a switch of the conversation
  (ADR o4wn7s §2 (4)), so something has to say which conversation's switch a consent follows.
- A connection through the PC is to one host and port. A discovery or a token call to another host (an authorization server
  that is not the quvi's own address) must not ride a connection made for the quvi.

## 2. Decision

- The consent link a conversation hands out names it: `/quvi-oauth/connect?upstream=link:<n>&session=<conversation>` (a quvi link
  or an MCP server with OAuth). The page counts the conversation only when it is the signed-in person's and still open.
- `QuviOAuthService.start` keeps the conversation with the pending consent; the callback's code exchange uses the route of
  the conversation the consent began in. Renewals use the route of the conversation whose call needs the token.
- A route is asked per request (`Net`): through the PC when that request's address goes there under the conversation's switch,
  from the server's own network otherwise, and failing in the PC's words when the app is not linked. A connection through the
  PC is let go once its answer has been read in full.
- A consent that began outside a conversation — the context screen's button, the login's run — is the server's own, as before.

## 3. Alternatives

- **Always through the PC for a private address, whatever the conversation.** One press by the person would open the PC for a
  consent without a conversation having asked for it, and the rule "one switch per conversation" would have an exception. The
  person was asked (2026-11-28) and chose the conversation's switch.
- **One connection per consent.** A host and port per channel makes an authorization server at another host fail or, worse,
  send a code to the quvi's host.

## 4. Consequences

- The context screen's connect button cannot consent to a quvi only the PC reaches; the page says to press the link a
  conversation gave, with the switch on and the app connected.
- A consent needs the person's app linked when the code is redeemed (the callback), as a call through the PC does.
- Each request of a discovery, a registration, an exchange and a renewal opens its own channel through the PC; the person's
  confirmation in the app is kept per conversation and host:port, so it is asked once.
