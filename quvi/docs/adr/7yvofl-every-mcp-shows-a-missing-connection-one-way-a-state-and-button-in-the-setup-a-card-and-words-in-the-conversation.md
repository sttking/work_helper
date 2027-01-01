# 7yvofl. Every MCP shows a missing connection one way — a state and a button in the setup, a card and words in the conversation — Decision Record

> ⚠️ **Partially superseded by ADR [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md)** (2026-12-07) — the quvi link as one of the kinds this shows: there is none; a quvi's surfaces show a missing connection as any registered server does.

> Date: 2026-11-17
> Affects: `../spec/access_tools.md` (I23) · `../spec/quvi_link.md` (I17) · `../spec/mcp_server.md` (I3) · `server/src/modules/mcp/McpConnect.ts` · `server/src/modules/mcp/McpConnectCard.ts` · `server/src/modules/access-tools/DoorRefusals.ts` · `server/src/modules/quvi/QuviRelayService.ts` · `server/src/controllers/login.controller.ts` · `web/src/chat/setup.tsx`

## 0. Summary / TL;DR

The main way to a consent is the **login**: a company account is sent through the consent for the in-house quvi and for 회사 DB once at login ([quvi_link.md](../spec/quvi_link.md) I31), and where the identity provider is the company's own single sign-on that ends with no screen, so the person presses nothing. What this record sets out is the **fallback**, for a person whose login step did not finish or whose consent ended later. They see the same thing for every kind of MCP — the in-house quvi, a quvi link, a registered MCP server and 회사 DB:

- in the **setup**, a state (connected · needed · ended · a server left to connect) and one button for what to do next;
- in the **conversation**, a card with that button, posted by the app, and a refusal in words for the model — not an address the model has to copy, and not a bare 401.

## 1. Context

- The MCP authorization specification (2026-07-28) requires a client to parse the `WWW-Authenticate` of a 401 and respond appropriately; it does not say when the person is asked or where the state is shown. The clients looked at differ: a status list with an action the person takes (Claude Code, OpenCode, Windsurf), a login opened at the 401 (Gemini CLI, MCP Inspector), or both.
- Before this, only 회사 DB handled the missing consent in full: its own state fields, its own words, a refusal in words in the middle of a conversation. The in-house quvi, a quvi link and a registered MCP server answered a bare 401 there, so the model got no words; the same consent address was built by hand in four places; the setup drew 회사 DB's note in code of its own.
- q-play's own login is the company's single sign-on, so a consent at the same provider needs no screen: the in-house quvi already takes its consent at login. A button the person presses is not how a consent should usually be given here; it is for the person the login step did not reach. The clients looked at above do not know which sign-in their user used, which is why theirs is a status list with an action.
- Words in a conversation are the model's to relay. A model that copies an address may drop or garble it, and nothing in the conversation was something to press.
- A card with a link button is already a way the app speaks in a conversation ([hbm8e8](hbm8e8-cards-get-their-own-type.md) kept cards; write and request cards are examples).

## 2. Decision

1. **The login is the main way.** The login step that already sends an account through the in-house quvi's consent sends it through 회사 DB's as well, one after the other, each best effort and never blocking the login (I31). Nothing below replaces it.
2. **One state for every MCP in the setup, as the fallback**: `connected`, `needed`, `lost`, and `step` (the consent is given but a server behind it is left to connect, each with the address that connects it). One component draws every row: a dot and a word, then the next action as a button — to the consent page, which opens in the person's own window, or, for a server left to connect, one button per server in a new tab.
3. **In the middle of a conversation**, a consent that is missing or ended is answered in words the model reads, naming the MCP as the person knows it, and the app posts one **connect card** — one per (conversation, MCP, reason) in ten minutes, kept in the process. The words do not carry the address: the card has the button. Where no card can stand (a triggered run, a call with no conversation) the words tell the person to connect in the setup.
4. **The address and the words are made in one place** (`McpConnect`), and a person reads only the names they know — "회사 DB", "사내 quvi" — never the name of the part that carries the call.
5. **What stays a bare 401**: a token that is unknown or does not match, a connection or account that changed in the middle of the turn, a link not the person's, a server not pinned to the turn, and a server that could not be asked at all. A refusal in words is only for a person whose consent is the thing missing.

## 3. Alternatives

- **A button in the setup as the main way to a consent** — what this record first made it. Not chosen: at the company's own sign-in a consent ends with no screen, so a step the person has to press is the wrong shape; the button stays for the person the login did not reach.
- **Open the login by itself at the 401, with no state in the setup** — the other half of what clients do. Not chosen alone: the setup already shows a state for the MCPs that use OAuth, and a status list with a button is what several clients offer. The card is the in-conversation half of it.
- **Keep 회사 DB's own handling** — leaves four kinds with three different answers to the same situation.
- **A callback that does not ask for the session**, to end the second q-play login when the consent returns to the system browser — changes who may complete a consent; not decided here.

## 4. Consequences

- Until mcp-fuse's authorization server is the company's single sign-on, the login's consent for 회사 DB cannot end without a screen, and a person is left with the fallback; the login step fails open so that it never blocks anyone.
- A card is only a link. It does not change by itself when the connection is made; the person asks again. Making it change needs the consent's callback to find the card.
- The card's memory of what it posted is in the process, so a restart can post one more.
- GWS tools have no per-person consent and no state.
- A triggered run has nobody to press a card and still ends as a failed run with its owner told (`triggered_conversations.md` I6).
- Not run: the cards in a live conversation, and the model's reading of the words, are checked in CI and by hand, not here.
