# m2lzjm. Another quring is operated through its own MCP Server, each write confirmed on the caller's card — Decision Record

> Date: 2026-12-26
> Decision: quring offers the tools a conversation has over its own settings, people and records as an MCP Server at `/mcp/quring`. A person connects it to another quring by signing in; every call runs as their account there, and every write is confirmed on a card in the conversation it was asked from.
> Rejected: driving the other quring's screens through a browser — it needs a check account there, sees pictures instead of values, and a press on a button is not a confirmation card; a service key between two qurings — it would act as no person, and the roles and the Audit Log of the other side would mean nothing; confirming on the other quring's screen — the person would leave the conversation for each change, which is the inconvenience this removes; offering every built-in tool — shell, files and Canvas belong to a conversation's sandbox, not to a deployment.
> 영향 도메인: orchestrator_adapter · quring_identity · deployment · ui_ux · ui_glossary
> 관계: partially supersedes [qr3nm9](qr3nm9-quring-is-quvi-agent-and-quvi-web-and-no-mcp-server.md) ("quring is no MCP server")

## 1. Context

A person working in one quring asked the agent to change an account on another and learned that it could not: a quring cannot operate another. The earlier product could, because it was an MCP client and an MCP server at once. ADR qr3nm9 had removed quring's MCP surface a week before as "a door nobody asked for". Now somebody had asked, and had asked for more than the Audit Log that surface carried.

What similar products do was read on 2026-12-26:

- The MCP draft on elicitation (<https://modelcontextprotocol.io/specification/draft/client/elicitation>): a server must not ask for a secret in a form, a client must make clear which server is asking, and a server must bind an elicitation to the client and the user, taking the user from the token.
- GitHub's MCP server (<https://docs.github.com/en/copilot/how-tos/provide-context/use-mcp/configure-toolsets>) lets whoever connects it choose toolsets and single tools, so what is exposed is a list, not everything there is.
- Kore.ai's platform MCP offers platform operations to an outside agent after a connect step; its page says nothing of how a write is confirmed.
- WSO2 API Manager's MCP server was seen only in a search summary; its page could not be opened, so nothing here rests on it.

## 2. Decision

- **Which tools**: People, Settings, Market, Apps, Memory and Skills, Conversation Triggers, the Audit Log, the operation logs and the person's own conversations, as a closed list in code. A tool added to conversations does not go out until it is added to the list.
- **As whom**: the person whose token it is. The token is minted by the quring being operated, for `/mcp/quring` alone, to a client the person consented to there. There is no service key.
- **Confirming**: the tool runs up to its card, the card goes back as a form elicitation, and the same call with the acceptance runs the tool again from the start. It writes only if the card it would show now is the card that was accepted. The state between the two calls is signed and holds the person, client, tool, arguments and card; its use is recorded once in the database, so any instance may take the second call.
- **Secrets** stay on the screen of the quring they belong to. Taking a secret by a link (URL elicitation) is not built: the refusal gives the address.
- **Telling two qurings apart**: the server declares that its tools stand under the name it is registered with, and the card's first line is written by the client from its registry, not by the server.
- **Cycles**: a call chain is one hop. A conversation opened on a quring through this door does not get the doors of other qurings attached, and only such a conversation takes words from outside. The mark is kept with the conversation, so it holds after a restart.
- **Talking to the agent there**: opening a conversation and each message in it is confirmed on a card, though a quring's own default chat hands work over without one. Words sent to another deployment run its agent with the person's rights there, and mistaking production for trial is as easy with words as with a setting. If a card for each message proves to be too much, this is the choice to revisit.
- **Closing it**: it is open by default. A System Admin closes the whole; a Group closes a tool to its members; on the connecting side a Group keeps the registered server to its members.

## 3. Why

The same tools with another confirmation step cost one class, while a second set of tools for outside callers would drift from the conversation's. Running the tool twice instead of keeping a prepared write means nothing is stored between the calls and a value that changed meanwhile is noticed rather than overwritten.

A form is trusted to have been shown to a person, and the server cannot check it. The person who consented to the client is the one who chose to trust it, and quring as the client keeps that trust: the acceptance is made from the person's press and the model is never given it. The limits that do not rest on trust are the person's own roles, the single use and the absence of secrets.

A server whose tools carry the names of the client's own built-in ones cannot be left to collision handling. The built-in tool would hide it, and for a person with no such role on the client's side the bare name would read as this quring's. Production and trial being mistaken for each other is the likeliest harm here, so the name is always there.

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I41 is the door; AGH-I29 and AGH-I40 name the tools and the card's first line.
- **`quring_identity.md`** — PID-I31 lets a Group keep an MCP Server to its members, so that a trial quring is not named to everyone as not connected.
- **`deployment.md`** — DEP-D20 forwards `/mcp/quring` and its metadata; no setting is needed for the issuer to mint its tokens.
- **`ui_ux.md`** — UX-A11 names the address in the connection details.

## 5. Intended asymmetries / exceptions

- `RecordTurnJudgement` is not offered though a conversation has it: it writes without a card.
- A client of the earlier MCP revision can read and cannot write, since that revision has no way to ask within a call.

## Appendix

### Changelog
- **2026-12-26** — Written.
