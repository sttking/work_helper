# 1ly3tk. The question how a quvi or an MCP server is entered is asked by one route, at the turn and at the call — Decision Record

> ⚠️ **Partially superseded by ADR [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md)** (2026-12-07) — the quvi link's half — the turn's and the relay's asking for a link; the registered server's half is all there is. The one route stands.

> Date: 2026-11-28
> Affects: `../spec/quvi_link.md` (I11) · `../spec/mcp_server.md` (I15) · `server/src/modules/quvi/credentialOverPc.ts` · `server/src/modules/quvi/QuviLinkService.ts` · `server/src/modules/mcp/McpServerTurnService.ts`

## 0. Summary / TL;DR

An earlier fix (#1929) sent a quvi link's "does it have an authorization server" question through the person's PC at the turn. That
left three places asking it from the server alone: the same question at a relayed call, for a quvi link, and both
questions for a registered MCP server. They all go through one function now, `credentialOverPc`.

## 1. Context

- That fix covered the turn's question for a quvi link only. The relay asks it again at every call
  (`credentialFor` is remembered five minutes), so a call made after the remembered answer was old asked from the server
  and, for an address only the PC reaches, failed — a long turn broke after its first minutes.
- A registered MCP server with OAuth asks the same question, at its turn and at its calls, and nothing there planned the
  address either: a private OAuth server could not be attached.
- The PC's route is chosen by each caller that opens a connection (`PcConnectService.plan` and `dispatcher`); a caller
  that does not call them goes from the server. Two services, two questions each, made the omission easy.

## 2. Decision

- One function, `credentialOverPc(oauth, pc, ask)`, plans the address, asks over the connection the PC gives (and lets it go),
  or from the server when the plan is direct or there is no conversation, and returns the plan with the answer. It is the
  only caller of `credentialFor` for a quvi link or an MCP server inside a conversation.
- With the app not linked (the PC refused) nothing is asked. A turn does not attach the server and says why in the PC's words;
  a call is refused in the PC's words.
- A server the switch is off for, with a private address the server cannot reach, says the switch exists (the MCP server's line
  as the quvi link's hint).
- The status line (`readyOf`, `namesOf`) has no conversation: it asks from the server, as before.

## 3. Alternatives

- **Make the remembered answer last for a private address.** It would hold the question's result past a quvi that changed, and
  the first answer would still have to come from somewhere.
- **One connection kind for quvi and MCP, with one service.** The two differ in what they register and how they are entered
  (two surfaces and an account id for a quvi before OAuth; one address and a key for an MCP server), so merging them is a
  larger decision; the route the PC is chosen by is what this ADR makes common.

## 4. Consequences

- A status line shows a private OAuth MCP server as not ready until a turn has asked about it over the PC.
- A call that asks again opens another channel through the PC (the person's approval is kept on the app); a turn's warmed
  channel is for the call itself.
- A private quvi or MCP server that has an authorization server can be asked about but not yet consented to: the code exchange
  and the refresh are still the server's own calls.
