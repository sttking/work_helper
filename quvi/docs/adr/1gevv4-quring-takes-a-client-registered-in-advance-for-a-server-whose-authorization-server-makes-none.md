# 1gevv4. quring takes a client registered in advance for a server whose authorization server makes none — Decision Record

> Date: 2026-12-22
> Decision: a registered MCP Server called with the person's own grant may name a client registered in advance at its authorization server (id, sealed secret, scope); quring uses it before its Client ID Metadata Document and Dynamic Client Registration, and the Settings screen offers it.
> Rejected: turning on the authorization server's experimental Client ID Metadata Document support — an enterprise cannot be asked to run experimental features; opening anonymous registration — it trusts a source address, which a NAT shares
> 영향 도메인: quring_identity

## 1. Context

quring became a client of a registered server only by its own Client ID Metadata Document or by Dynamic Client Registration
(PID-I5). An enterprise authorization server often admits neither: anonymous registration is closed so that no one can mint
clients that sign people in, and Client ID Metadata Documents are new and, in Keycloak 26.8, an experimental feature. Against
such a server every consent ended in "could not connect to the authorization server" (the registration was refused), and the
reading of an address already said so: "it may accept only a client registered in advance, which quring cannot hold yet". The
code carried a pre-registered client from quvi-data, but the registration screen offered no way to give one and the spec
named neither.

## 2. Decision

- A registration of a server that does not trust quring may name a client registered in advance: its id, its secret (sealed
  at rest, never shown again; empty for a public client) and the scope to ask for. quring uses it first; without one it
  becomes a client by its Client ID Metadata Document, otherwise by Dynamic Client Registration, as before.
- The consent asks for that scope; a client quring made for itself asks for none.
- Settings → MCP Server offers the client when registering a server that does not trust quring, on by itself when the reading
  found an authorization server that takes neither registration nor documents, and shows the address the person returns to,
  which the client must allow.
- Changing the client is removing the server and registering it again, as for the name and the address.

## 3. Why

The MCP authorization specification orders the ways a client identifies itself: registered in advance, then a client metadata
document, then dynamic registration. quring implemented only the last two, so the first deployment against an enterprise realm
could not consent at all. Holding one secret per such server is the price; it is what every OAuth client of a closed
authorization server holds, and it never reaches a person, a conversation or a response.

## 4. Consequences

- **`quring_identity.md`** — PID-I5 (how quring becomes a client; the scope it asks for) and PID-I36 (what a registration holds,
  what the screen offers, why a registration may hold a secret).
