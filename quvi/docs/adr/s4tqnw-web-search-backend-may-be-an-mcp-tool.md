# s4tqnw. A web search backend may be an MCP Server's search tool — Decision Record

> Date: 2026-11-19
> Decision: Besides the three provider searches, a Universe may name one tool of a registered MCP Server as the search
>   backend of `SearchWeb`. The agent still calls only `SearchWeb`; the backend takes the question in the tool's question
>   argument and reads its result into the same answer and sources.
> Rejected: provider searches only — quvi ships one build to every customer, and a deployment that already runs its own
>   search, or has one behind an MCP Server, would have no way to use it; wiring the MCP search tool straight to the
>   Orchestrator node — each server's arguments and result differ, so the agent's contract and the refusal, failure and
>   grounding rules would differ per deployment; a common search result format to require of MCP Servers — none
>   exists, and a deployment's own search will not be rewritten for quvi.
> 관계: Partially supersedes ADR [`kxw4jd`](kxw4jd-web-search-is-a-built-in-tool-on-the-providers-search.md) — its
>   rejection of "a search service attached as an MCP server".
> 영향 도메인: `web_search`

## 1. Context

ADR `kxw4jd` put web search on the model provider's own search and rejected a search service attached as an MCP
server, because one customer would not let an outside search service handle questions. That reason holds for that
customer, but the rejection was written as a rule for the product. quvi is one build for every customer: an enterprise
may already run an in-house search, or reach a search service through an MCP Server it approved, and those differ in
how they are called and what they return. MCP fixes how a tool is called, not what a search tool takes or returns.

## 2. Decision

- The search backend is one of: Gemini `googleSearch`, Claude `web_search`, OpenAI `web_search`, or an MCP search tool
  the Universe names by its namespaced name.
- The agent sees one contract, `SearchWeb(query)` returning answer, sources, grounded and truncated; the backend absorbs
  each implementation's shape (WS-C3).
- An MCP search tool is called as the turn's authenticated user, through the deployment's MCP Server registration and
  its auth. An account link it asks for ends the turn (WS-I8).

## 3. Why

- The earlier rejection was about one customer's outside party, not about MCP. As one choice per Universe, an MCP
  search tool adds nothing to a deployment that does not choose it — that customer keeps the provider search.
- Keeping `SearchWeb` in front keeps the refusal, failure and grounding rules in one place, which a directly wired MCP
  tool would scatter across deployments.

## 4. Consequences

- **`web_search.md`** — search backend now covers provider searches and MCP search tools; WS-I2, WS-I3, WS-I4, WS-I5,
  WS-C2, WS-A1 and Out of scope revised; WS-I8, WS-C3, WS-A3 added.

## Appendix

### Changelog
- **2026-11-19** — Written.
