# kxw4jd. Web search is a built-in tool on the model provider's own search — Decision Record

> ⚠️ **Partially superseded by ADR [s4tqnw](s4tqnw-web-search-backend-may-be-an-mcp-tool.md)** (2026-11-19) — the
>   `Rejected:` entry "a search service attached as an MCP server" no longer holds: an MCP Server's search tool is now
>   one backend a Universe may choose. Still valid: `SearchWeb` as a built-in tool with one contract, the provider
>   searches, choosing per Universe apart from the language model, and the server and key rules for a provider search.

> Date: 2026-11-19
> Decision: The Orchestrator searches the public web through a built-in tool, `SearchWeb`, whose backend is a model
>   provider's built-in search (Gemini `googleSearch`, Claude `web_search`, OpenAI `web_search`), chosen per Universe
>   apart from the language model.
> Rejected: a search service attached as an MCP server — a customer refused outside services; the provider's remote MCP
>   server — per-user OAuth that does not fit how quvi authenticates; turning search on in the language model call
>   itself — the OpenAI-compatible interface most connections use cannot carry it; a deployment environment setting —
>   moved to the settings screen so an operator can turn it on without a restart.
> 영향 도메인: `web_search` (new), `nl2sql_runtime`

## 1. Context

Users ask the chat questions that mix the organization's data with outside facts — a standard's limits, a price trend,
industry news. quvi had no way to search the web. The first candidate was an outside search service attached as an MCP
server, which works with no code change. A customer refused it: it would not let an outside search service handle
questions, while a search through the model provider it already pays for and uses was acceptable.

Two facts shaped what was possible. A provider's search exists only on its own interface (`generateContent`, Messages,
Responses), while the language model connections quvi uses are mostly OpenAI-compatible, where search options are
rejected. And a deployment that reaches its provider through an in-house gateway can call the provider's native
interface on the same address and key once the gateway passes that path.

## 2. Decision

- `SearchWeb` is a built-in tool of the Orchestrator, opt-in by wiring, deferred, taking one question and returning an
  answer, sources and whether the answer is grounded.
- Its backend is a provider's built-in search, chosen per Universe on the settings screen ("웹 검색"), with an optional
  search model. The language model is untouched.
- The server and key come from the language model connection when the provider matches or the connection is a gateway;
  otherwise from the provider's public address and its entry in the LLM key file. No address field on the screen.

## 3. Why

- Searching through the provider the deployment already uses adds no outside party, which is what made it acceptable.
- Keeping the backend apart from the language model lets a deployment whose model cannot search (an open model behind
  a gateway) search through another provider's model, and lets a cheaper model of the same provider run the search.
- Deriving the address from the provider covers every deployment that exists without another setting; the one case it
  leaves out (another provider through a gateway with another key) has no deployment.

## 4. Consequences

- **`web_search.md`** — new domain: WS-I1–WS-I7, WS-C1–WS-C2, WS-A1–WS-A2.
- **`nl2sql_runtime.md`** — NR-I18 lists `SearchWeb` among the Orchestrator's built-ins and names it as the one that
  reaches outside (WS-A1).

## Appendix

### Changelog
- **2026-11-19** — Written.
