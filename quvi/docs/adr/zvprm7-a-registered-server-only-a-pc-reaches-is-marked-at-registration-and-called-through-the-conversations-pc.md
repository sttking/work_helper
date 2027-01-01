# zvprm7. A registered server only a PC reaches is marked at registration and called through the conversation's PC — Decision Record

> Date: 2026-12-23
> Decision: a registered MCP Server that quring cannot reach, and a person's PC can, is marked so when it is registered. Only marked servers are called through the PC, under the switch of the conversation that calls them.
> Rejected: every registered server at a private address goes through the PC — quvi-data itself sits at a private address beside quring, so it would stop answering every conversation without the switch; quring tries directly and falls back to the PC at each call — every call to such a server would wait out a connection that never succeeds, and a server that is briefly down would raise an approval window on someone's PC
> 영향 도메인: app_shell, quring_identity, orchestrator_adapter, quvi_app

## 1. Context

A conversation has a switch that sends its connections to addresses that are not public through the desktop app of the person who made it (ADR o4wn7s). The sandbox's connections went that way, but the calls to registered MCP Servers did not: quring makes those itself, from its own network. A server that answers only on a VPN the person's PC is on could be neither registered nor called.

quring's predecessor decided by the address: a private address went through the PC (ADR 1ly3tk), and so did the consent (ADR jr8dtx). There a server was entered by a person for themselves. In quring the registry is one for the whole deployment, and most of it is at private addresses quring reaches well.

## 2. Decision

- Registering reads the server from quring first. When that does not connect and the registration was asked in a conversation whose switch is on, it reads it again through that conversation's PC, and a server read that way is registered with the mark. Nobody sets the mark by hand.
- A marked server is called only for a conversation. With the switch off it is left out of the turn at once and the model is told why.
- The rule of one request is by its own address: a public authorization server of a marked server is called directly.
- The consent link carries the conversation it was given in, so the code's exchange goes the same way as the calls.
- TLS ends at quring and at the server. Over plain `http` only the token of the person who made the conversation goes through their PC.
- Quvi Apps and Conversation Triggers do not use a marked server.

## 3. Why

Whether quring reaches a server is a fact about the deployment's network, known at the moment of registration and rarely changing. Finding it out once, there, costs one failed connection; finding it out at each call costs one at every call. Asking the person registering to say it would only let them say it wrong.

The switch stays one per conversation. A Quvi App has no conversation, so it has no switch and no PC whose owner agreed. A trigger's reading happens with nobody present, and the app asks its person before it opens a new address.

## 4. Consequences

- **`app_shell.md`** — SHL-C17 is new: when a request goes through the PC, when it is not sent, and who is told.
- **`quring_identity.md`** — PID-I36 gets the mark and what it closes; PID-I37 the conversation in the ticket.
- **`orchestrator_adapter.md`** — AGH-I29 leaves such a server out of a turn that has no way to it.
- **`quvi_app.md`** — a call to such a server is answered as not found.
- The Settings screen has no conversation, so it cannot register such a server; its message sends the person to a conversation.
- A server whose network changes so that quring reaches it keeps the mark until it is removed and registered again.

## 5. Intended asymmetries / exceptions

- The switch being off is told to the model and not to the person; every other reason is told to both.

## Appendix

### Changelog
- **2026-12-23** — Written.
