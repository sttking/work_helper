# k7v2sd. A secret card of the data server is decided from the chat, on quring's own page — Decision Record

> Date: 2026-12-25
> Decision: quring declares URL-mode elicitation to a data door (`…/mcp/data`) only, keeps the card token of the link it answers with, and
>   puts up a confirmation that opens quring's own page of that card. Approving in the chat means "I decided there"; the server's answer
>   says how it ended.
> Rejected: showing the server's link as it is — in a deployment whose quvi-data has no web_quvi in front, that address has no page, and
>   quring would send people to an address a server names; declaring URL mode to every server — quring has no page for another server's
>   link, so an answer that used to come as text would become a question it cannot put; typing the secret on the chat's card and applying it
>   from the agent — the value would pass through the agent, which ADR qab9fz rules out.
> 영향 도메인: orchestrator_adapter · app_shell
> 관계: extends ADR [qab9fz](qab9fz-on-mcp-a-secret-card-opens-as-a-quvi-page-the-client-links-to.md)

## Context

quring already draws the secret card page and its door to quvi-data, for links that other MCP clients open. Its own conversations declared
form elicitation only, so quvi-data answered a card with a secret by saying that nothing was written and that the person does it on the
console. A deployment that keeps only quvi-data's MCP surface (control-plane#1150) has no console: changing a DB Source's password or
issuing an API Key had no way left.

## Consequences

- An operator's work that takes or issues a secret can be finished from a quring conversation.
- The card token now passes through the agent and stands in the entry while it waits. It is signed, expires in 30 minutes, opens only for the
  person it names once signed in, and holds no secret.
- A person who presses before deciding gets the same card again.
- The page's address carries the registered name of the server that raised the card, and the page's door goes to that server only; with
  several data doors registered each card reaches its own. A link another MCP client opened has no name and goes to the first data door.
- A data door reached through a person's PC is not told that quring can ask by link: the page's door cannot reach it.
