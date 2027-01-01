# w7cq4h. The self-run agent reads a page at an address, fetched by the server from public addresses only — Decision Record

> Date: 2026-12-25
> Decision: quring's self-run agent gets a built-in tool, `FetchWeb`, that reads the page at one address. The server makes
> the request, connects only to public addresses it judged itself, and offers the tool exactly where web search is on.
> Rejected: leaving pages to web search — a search returns an answer about pages, not the page; opening the sandbox's
> network for it — a shell with a network reaches everything the container reaches; a switch of its own.
> 영향 도메인: web_search

## 1. Context

Web search was ported to quring without fetching, and `web_search.md` kept reading a page at an address out of scope. So
"read this link and summarize it" and "check the original of that source" could not be done on the self-run agent, while
Claude Code and Codex, which run in the same product, have a tool of their own for it (#12468).

## 2. Decision

- `FetchWeb(url, offset)` returns a page as Markdown, in parts that fit the model's window. What is not text goes to the
  workspace and is read through the extraction uploads already have.
- The server resolves the name, refuses when any resolved address is not public, and connects to an address it judged. Every
  redirect starts over. The request carries nothing of the person.
- It follows the web search setting. A Group can turn each of the two tools off alone.
- HTML is parsed with jsoup, a new dependency of quring-agent (pure Java, MIT, nothing transitive).

## 3. Why

The request leaves from inside the customer's network, so the danger is not the page but the address: an internal system or
the cloud's metadata address. A judgement that the connection does not hold to is no judgement, hence the pinned address. That
is also why no outbound proxy is used: the proxy would resolve the name again.

One setting for both tools, because what the operator decides is whether the deployment reaches the web. HTML in the wild is
too irregular for a parser of our own.

## 4. Consequences

- **`web_search.md`** — WS-I9, WS-I10, WS-I11, WS-C4 and WS-A4 are new; WS-I1 and WS-A1 cover both tools; the out-of-scope line
  is gone.
- A deployment that already has web search on gets `FetchWeb` with the upgrade. One that wants search alone turns `FetchWeb`
  off in a Group.
- A deployment that reaches the internet only through an HTTP proxy cannot fetch; calls end with `WEB_FETCH_FAILED`.

## Appendix

### Changelog
- **2026-12-25** — Written.
