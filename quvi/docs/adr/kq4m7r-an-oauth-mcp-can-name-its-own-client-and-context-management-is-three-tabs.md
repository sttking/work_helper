# kq4m7r. An OAuth MCP can name its own client, a lost connection is told from a new one, and context management is three tabs — Decision Record

> ⚠️ **Partially superseded by ADR [ladkbz](ladkbz-a-registered-mcp-server-is-always-a-persons-own.md)** (2026-12-07) — §2 (7), the admin's count of who consented, (10), the source "공용" on the MCP tab's rows, and (11), the admin screen's shared-MCP section: a registered server is always a person's own, and a row names no source. The client made for the app (§2 (1)–(4)) stands for a person's own server — the person who registers it enters it (a registration is not edited: removed and registered again), and its consent states (§2 (5)–(6)) and the three tabs are unchanged.

> Date: 2026-10-22
> Affects: `../spec/mcp_server.md`(I11–I14) · `../spec/quvi_link.md`(I30) · `../spec/ui_ux.md` · `../cp_share/deployment.md` · `../../contracts/src/chat.ts` · `server/src/modules/mcp/McpServerService.ts` · `server/src/modules/quvi/QuviOAuthService.ts` · `server/src/modules/webchat/ChatSetupService.ts` · `server/src/controllers/context.controller.ts` · `server/src/controllers/quvi-link-console.controller.ts` · `server/src/db/schema/mcp_server.ts`·`quvi_oauth_lost.ts` (migration 0068) · `web/src/context/` · `web/src/mcp/` · `web/src/chat/setup.tsx`

## 0. Summary / TL;DR

[xe41x7](xe41x7-a-registered-mcp-can-sign-people-in-with-oauth.md) let a registered MCP sign people in with OAuth, and left
four things out: a server that accepts neither a client metadata document nor dynamic registration could not be signed in to; a
person could not tell a connection that was never made from one that ended on its own; a person could not end a connection; and
on 내 컨텍스트 관리 the quvis, Flow and the registered servers were three separate sections among memory and skills, each with
its own form. This decision adds the first three and redraws the screen: **the client its operator made for q-play can be
entered, per server; a connection that ended on its own is remembered and shown as "reconnect"; a person can end their own;
and 내 컨텍스트 관리 is three tabs — 메모리, 스킬, MCP — where the MCP tab is one list of everything a conversation can carry.**

## 1. Context

- **Some authorization servers register nobody and fetch no document.** A Keycloak realm answers a dynamic registration with a
  403 and has no metadata-document support; the in-house quvi's identity provider is one, and there the client is a
  pair of environment variables, which cannot be per server. xe41x7 §2.6 left this for the first server that needs it.
- **A consent that ends on its own was invisible.** A refusal of a renewal deletes the grant (`quvi_link.md` I28), so the next
  look at the list says "not connected" — the same as a server never connected. The person is not told that something they had
  stopped working, and the conversation's line says "connect" where the truth is "connect again".
- **The screen had grown by sections.** Memory (shared, mine, auto), skills, MCP, Flow's key and the person's quvis stood in one
  column, and finding a kind meant scrolling past the others. Flow and the quvi are MCP to the person; only how they are reached
  and what they take to set up differ.

## 2. Decision

1. **A server with OAuth may name the client its operator made for q-play: an id, optionally a secret, optionally a scope**
   (decided 2026-10-22; it replaces xe41x7 §2.6). The default stays "the standard way" — the app's metadata document, else
   registration — and the form says to enter a client only when the server blocks both. A client entered by hand is tried
   first, before the document (the specification's order, xe41x7 §2.5).
2. **The secret is sealed with the key the tokens are sealed with, and is never given back.** A screen gets the client id, the
   scope and whether a secret exists. An edit with an empty secret keeps the stored one while the client id is the same, and
   makes the client public under another id. Without the key nothing can be kept, and a secret is refused. The admin audit masks
   `clientSecret` as it masks `apiKey`.
3. **Naming another client — another id, scope or secret, or none — ends every person's consent for that server.** A token
   belongs to the client it was issued to, and a renewal with another one would be refused. The edit sheet says so before it is
   saved.
4. **A scope named for a client replaces the one the server's resource lists; none named, the server's own is asked for.**
5. **A connection that ended without the person ending it is remembered** in a table of its own (`quvi_oauth_lost`, one row per
   person and upstream, a reason code and a time; no secret). It is written when a renewal is refused, when the refresh token
   has run out, or when the server stops offering OAuth; it is cleared when the person connects again, ends the connection
   themselves, or the server is removed. A screen then says **연결됨 / 연결 필요 / 다시 연결 필요**, and the last is red with
   what it costs: a conversation that picked the server cannot call it until the person connects again.
6. **A person can end their own connection** (`연결 끊기`): the token is deleted here and not revoked at the server, as when a
   server is removed. It is not "lost" — they did it — and the state goes back to 연결 필요. The registration stays.
7. **The admin's list of a shared server shows how many people hold a consent, and nothing about whose, and no token.**
8. **The new conversation's panel holds the box of a registered OAuth server until the person has connected it** and puts
   [연결] where the box is. A pick made before the connection ended can still be taken out, and a setup that already holds the
   server is still accepted — the turn already leaves it out and says why (xe41x7 §2.3). The in-house quvi and a quvi
   link show "reconnect" when a consent of theirs is known to have ended, and stay pickable: the panel does not ask their
   authorization servers, so it cannot say they need one.
9. **내 컨텍스트 관리 is three tabs: 메모리, 스킬, MCP** (decided 2026-10-22). The tab is kept in the address's hash
   (`#mcp`), so a link or the return from a sign-in lands on it; `#memory` was already the auto memory's anchor and opens the
   메모리 tab. Each tab says how many it holds, and MCP carries a dot while a server waits for the person to connect. All three
   are drawn and one is shown, because each reads its own data once and the counts need it.
10. **The MCP tab is one list, the one the new conversation's panel is made from, joined with each kind's own detail**: the
    in-house quvi, Flow, the person's quvis, the registered servers and the app's tools that need nothing from the person. A
    row carries where it comes from (앱 제공 / 내가 등록 / 공용) and how it is reached (API 키 · q-play 로그인 · quvi · OAuth ·
    헤더 키 · 키 없음), and opens the sheet that kind needs: a key for Flow, the account for a quvi, the connection for a server
    with OAuth. Registering is one sheet that asks the kind first (일반 MCP / quvi) and then, for a general one, how it is
    reached (없음 / 헤더 키 / OAuth). The storage stays as it was — Flow's key, the quvi links and the registered servers are
    three tables — and only the screen is one.
11. **The admin screen keeps its shared-MCP section, with the same registration form and the edit sheet's client fields.**

## 3. Alternatives

- **Keep the client as environment variables.** One pair per deployment serves the in-house quvi and cannot serve a second
  server; a per-server entry is the same data where the operator who knows it can reach it.
- **Store the secret in plain text, as a header key is.** A header key is the server's own credential for the app; a client
  secret lets whoever holds it act as q-play at the authorization server. It rides the key the tokens already depend on.
- **Keep the ended grant in `quvi_oauth_grant` with a marker.** That table's rows are read by the renewal and the relay on every
  call; a marker there turns each of those reads into a branch. A table of its own leaves them untouched, and removing it
  removes nothing a call depends on.
- **Show "연결 필요" for every kind alike.** What the person has to do differs (connect, connect again), and a connection lost
  at 3 a.m. looks like a server that was never set up.
- **Fold Flow and the quvis into the registered-server table.** Flow is not a server the person registers (the app reaches Flow's
  REST API with their key, 3xmrlr) and a quvi has account ids, surface paths and a password; one table would carry columns most
  rows leave empty. A list is not a table.
- **Show the three kinds as sections that fold.** A fold keeps the page long and hides the counts.

## 4. Consequences

- **A secret is only as readable as the token key.** If `QPLAY_QUVI_TOKEN_KEY` changes, a stored secret cannot be opened: the
  client is then offered without it, the server refuses it, and the admin enters the secret again. The tokens are lost the same
  way (`quvi_link.md` I28).
- **Changing a client signs everyone out of that server.** Deliberate (§2.3); the edit sheet warns before.
- **Nothing here ran against a real authorization server.** The client, the scope and the secret on the exchange and the renewal
  are tested against a simulated one, as xe41x7's paths are.
- **A connection that ended before this change is not known to have ended.** Only an ending after the migration is remembered;
  earlier ones read as "연결 필요".
- **A lost record outlives a person's interest in it** until they connect, end the connection, or the server goes. It holds an
  email, an upstream, a reason code and a time.
- **One more query per MCP on the setup list for the quvi and the in-house quvi** (their stored state, no call to the quvi), and
  one per registered OAuth server.
- **A link to `/context` without a hash opens 메모리**, as the page opened with memory first before.
