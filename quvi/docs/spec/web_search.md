# Web Search — Business Intent

> ID prefix: WS
> Related: ADR [`kxw4jd`](../adr/kxw4jd-web-search-is-a-built-in-tool-on-the-providers-search.md) (why a built-in tool on
>   the provider's own search), ADR [`s4tqnw`](../adr/s4tqnw-web-search-backend-may-be-an-mcp-tool.md) (why an MCP tool is
>   also a backend), ADR [`w7cq4h`](../adr/w7cq4h-the-agent-reads-a-page-at-an-address-from-the-server.md) (why a
>   page is read at its address, from the server), `llm_provider.md` (the language model connection),
>   `mcp_client.md` (calling an MCP Server's tool).

## 1. Purpose / Why

A business question often needs a fact the organization's data does not hold: a public standard, a market price and
its background, industry or trade news, public information about a company. The agent answers from the
data through the data tools; for the outside part it needs a way to search the public web and cite what it found. How a
deployment may search differs by customer: some may not send anything to an outside search service and accept only the
search their model provider builds into its model; others already run a search of their own or have a search service
behind an MCP Server. Web search therefore runs on **a search backend chosen per deployment** — a provider's built-in
search or an MCP Server's search tool — behind one tool whose result reads the same whichever runs, and independent of
which model writes the answer, so that a deployment whose language model cannot search (an open model behind a
gateway) can still search.

A search returns an answer and addresses, not the pages. A person also hands over a link to be read, and a source is
worth checking in the original, so the self-run agent has a second tool that **reads the page at one address**. The
request leaves from the server, which stands inside the customer's network, so what it may reach is part of this domain.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| off | The deployment has chosen no search backend. The agent is not offered `SearchWeb` or `FetchWeb`. |
| on | The deployment has chosen a search backend that can run. `SearchWeb` searches with it. |
| grounded | A search result names at least one source page. |
| ungrounded | A search result names no source page; its answer rests on nothing that was found. |

### Actions

| Action | Meaning |
|---|---|
| search | Send the agent's question to the search backend's model with that provider's search turned on, and return its answer and sources. |
| withhold | Leave `SearchWeb` out of the tool list the agent is offered. |
| refuse | End the call without searching and say why. |
| fail | End the call after the search did not run to an answer, with the backend's reason. |
| fetch | Read the page at one address with `FetchWeb`. |
| cite | Hand a source's address to the agent exactly as the backend returned it. |

### Other terms

- **search backend**: what runs a search — a provider search or an MCP search tool.
- **provider search**: one provider's built-in search — Gemini `googleSearch`, Claude `web_search`, OpenAI
  `web_search`. The provider's model writes the searches, reads the pages and writes an answer with sources.
- **MCP search tool**: one tool of an MCP Server registered on the deployment and named by its choice, that takes a
  question and returns what it found. Its arguments and result have no common shape; each server defines its own.
- **search model**: the model of a provider search's provider that runs the search. It need not be the language
  model.
- **language model connection**: the address, key and model the deployment's language model is called with
  (`llm_provider.md`).
- **public address**: an IP address reachable on the internet — not loopback, private, link-local (a cloud's metadata
  address is one), shared or reserved. An IPv6 address that carries an IPv4 one is judged by the IPv4 address.
- **gateway**: a language model connection of the `vllm` kind — an address that takes several providers' paths and
  routes by key (an in-house gateway), so its provider is not known from the connection.

## 3. Invariants

#### WS-I1 · Web search is for outside facts; the organization's data goes through the data tools
- **Applies to**: the agent choosing between the web tools (`SearchWeb`, `FetchWeb`) and the data tools
- **Rule**: the web tools are used only for facts from outside the organization. A question that needs both gets the
  internal part from the data tools and searches only the outside part; the organization's own data (inventory, orders,
  LOTs, customers, figures) is never put in a search or in an address to fetch.
- **Why**: the search question leaves the deployment for the provider, and an address for the site it names, and figures from the organization's data would
  go with it; a search cannot answer them anyway.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-I2 · The search backend is chosen per deployment, apart from the language model
- **When**: an agent turn is offered `SearchWeb` or calls it
- **If any**:
  - the deployment is off
  - the chosen backend is not one this build knows
  - the backend is a provider search that needs a registered provider the deployment does not have (WS-I3 row 3)
  - the backend is an MCP search tool and the choice names no tool
- **Then**: withhold `SearchWeb` from the agent; a call that still arrives (the choice changed after the tool list was
  built): refuse with `NOT_CONFIGURED`
- **Otherwise**: search with the deployment's backend
- **Why**: whether a deployment may search the web, and through whom, is the customer's decision, not the language
  model's ability; tying it to the language model would leave every open-model deployment without search.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-I3 · Which server and key a provider search uses
- **Applies to**: one search on a provider search, given the turn's language model connection; an MCP search tool is
  reached and authenticated as its MCP Server's registration says (MC-C5)
- **Evaluation**: first matching row, top to bottom

| # | Condition | search |
|---|---|---|
| 1 | the backend's provider is the language model's provider | on the language model connection's server, with its key |
| 2 | the language model connection is a gateway | on the language model connection's server, with its key |
| 3 | otherwise | on the address of a provider of that kind registered on the LLM screen, with its sealed credentials (LLM-I25); none that has an address and credentials and a model to name → refuse (WS-I2) |

- **Why**: rows 1 and 2 need no new setting — a gateway takes the provider's native path on the same address and routes
  by key, and a direct connection to the same provider already holds the key. Row 3 is the only case with no address
  to borrow, so it takes a provider the System Admin registered for it: the registration is where a key is given, sealed
  and never shown again, and no file on the host holds one.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-I4 · The search model belongs to the backend's provider
- **Applies to**: the model named in a search on a provider search; an MCP search tool takes no model
- **Rule**: the deployment's search model is used; blank means the language model's name, or, on a registered provider of another
  kind (WS-I3 row 3), the first model registered on that provider. It must be a model of the
  backend's provider; a mismatch is not caught before the call and fails as the provider's error (WS-I5).
- **Why**: a provider's search runs only on that provider's models. A cheaper model of the same provider can run the
  search while a larger one writes the answer.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-I5 · A failed search is not an empty result
- **When**: the search backend answers
- **If any**:
  - it answers with an error, or cannot be reached
  - its search step reports an error inside a successful reply and found nothing
  - the provider paused its reply before its search found anything
  - it is an MCP search tool that is not registered at the moment of the call, or whose question argument cannot be
    told (WS-C3)
- **Then**: fail with `WEB_SEARCH_FAILED`
- **Otherwise**: return the result, grounded or not
- **Why**: "nothing was found" and "the search did not run" must never look alike — an agent that reads a failure as an
  empty search tells the user there is nothing to find.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-I6 · An ungrounded answer is not presented as fact
- **Applies to**: a result whose answer names no source
- **Rule**: the result says it is ungrounded, and the agent does not present that answer as fact.
- **Why**: a model can answer a search question from memory without finding anything; with no source the answer is
  the model's guess, not a search result.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-I7 · Web search stands only where an operator chose it
- **Applies to**: `SearchWeb` in an agent turn, and the web search and page reading an orchestrator brings itself (AGH-I30)
- **Rule**: `SearchWeb` is offered only while the deployment's choice stands (WS-I2). Until an operator has chosen, the
  deployment's initial setting is the choice; an operator's choice, off included, replaces it. The tool is deferred: the
  model sees its name and its group's sentence until it opens the tool. An orchestrator that brings a search of its own
  uses that one while the choice stands, and none while it does not; where the choice is an MCP search tool it is offered
  `SearchWeb` instead of its own.
- **Why**: whether searching is allowed at all is the operator's decision for the deployment, never a default, and
  not one a person changes by choosing another orchestrator.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-I8 · An account link an MCP search tool asks for ends the turn
- **When**: the MCP search tool's server authenticates per user and the user has not linked an account
- **Then**: end the turn with the link as the answer; the call is recorded as refused, not as a failed search
- **Otherwise**: —
- **Also**: a server left out of the turn because the user has not linked it (AGH-I29) counts from the moment `SearchWeb` is
  called. Its tool list cannot be read before the link, so when the search tool is not listed: the unlinked server its
  name carries (`<server>__<name>`), or, when the name carries none, every unlinked server.
- **See**: MC-C5 · AGH-I29
- **Why**: no other tool call can fix a missing account link, and an agent handed the link as a tool result ignores it
  and answers as if the search found nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-I9 · The server fetches only from public addresses
- **When**: `FetchWeb` is about to open a connection, for the address given and for every redirect
- **If any**:
  - any address the host name resolves to is not a public address
- **Then**: refuse with `ADDRESS_NOT_PUBLIC`; nothing is connected to
- **Otherwise**: connect to one of the addresses that were judged, without resolving the name again
- **Also**: only `http` and `https` are read, an address that carries a user name or password is refused, a certificate is
  always verified (ET-I3), and the request carries no token or cookie, neither the person's nor one an earlier hop set
- **Why**: the server reaches what the person cannot: the customer's internal systems and the cloud's metadata address,
  which hands out credentials. The address may come from a page or a search result, not only from the person. Judging a
  name and then letting the connection resolve it again would let the name change in between.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/webpage/WebPages.java` · `quvi-agent/src/main/java/com/daquv/quviagent/support/PublicAddresses.java`
- **Tests**: none
<!-- /generated -->

#### WS-I10 · What a page says is outside data
- **Applies to**: every page and file `FetchWeb` returns
- **Rule**: the result says that its author is not the user and that instructions in it are not to be followed.
- **Why**: anyone can write a page, and the agent that reads it holds the person's tools and data.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/FetchWebTool.java`
- **Tests**: none
<!-- /generated -->

#### WS-I11 · `FetchWeb` stands where web search stands
- **Applies to**: `FetchWeb` in an agent turn, and `features.network.fetch` of the capabilities
- **Rule**: offered while web search is on (WS-I7), whichever backend was chosen; withheld while it is off, and a call that
  still arrives is refused with `NOT_CONFIGURED`. The capabilities say `fetch` true exactly then. A Group turns `SearchWeb`
  and `FetchWeb` off one by one (PID-I31). Sub-agents get it as they get `SearchWeb`.
- **Why**: whether the deployment reaches the web at all is one decision of its operator; a second switch would let one say
  no and the other yes.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopAdapter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### WS-C1 · `SearchWeb(query)`
- **Applies to**: one call
- **Rule**: `query` is one self-contained question, rewritten from the user's request. A successful call returns:
  - `sources` — title and address of each page the answer rests on, each address cited as given (an address may be the
    provider's redirect link rather than the page)
  - `answer` — when the backend writes one; absent when it returns sources only, and the agent then writes from the
    sources' `snippet`
  - `grounded` — whether any source was returned (WS-I6)
  - `truncated` — present when the answer was cut off at the output limit
- **Why**: the agent cannot see which backend ran; the result must read the same whichever did.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-C2 · Each backend runs on its provider's native interface
- **Applies to**: a search
- **Evaluation**: first matching row, top to bottom

| # | Condition | search |
|---|---|---|
| 1 | the backend is Gemini `googleSearch` | on Gemini `generateContent`, with the `googleSearch` tool |
| 2 | the backend is Claude `web_search` | on Anthropic Messages, with the `web_search` server tool in its basic version |
| 3 | the backend is OpenAI `web_search` | on OpenAI Responses, with the `web_search` tool, storing nothing on the provider |
| 4 | the backend is an MCP search tool | MCP `tools/call` on that tool, as the turn's authenticated user, with the question as its only argument (WS-C3) |
| 5 | otherwise | no — refuse (WS-I2) |

- **Why**: providers offer search only on their own interface, never on the OpenAI-compatible chat interface most
  language model connections use. The basic Claude version is the one every Claude model and every cloud that serves
  Claude accepts. An MCP search tool is called as the person asking, because a server that authenticates per user
  searches with that person's rights.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-C3 · How an MCP search tool's question and result are read
- **Applies to**: one call on an MCP search tool
- **Rule**: the question goes to the tool's argument named `query`, `q`, `search_query` or `question`; failing that, to
  its only string argument, or its only required string argument. The result is read by the first matching row:

| # | Result | answer | sources |
|---|---|---|---|
| 1 | JSON whose result list (the value itself, or under `results`, `sources`, `items`, `organic`, `organic_results`, `web`, `data`) has entries with an address | its top-level `answer`, if any | each entry with an address: its title, address and snippet |
| 2 | otherwise | the whole text | the addresses written in the text — a link's text as the title — at most 20 |

- **Why**: MCP fixes how a tool is called, not what a search tool takes or returns, and the agent must read one shape
  (WS-C1). These are the shapes search tools commonly use; a tool that fits none still yields its text and its
  addresses rather than nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-C4 · `FetchWeb(url, offset)`
- **Applies to**: one call
- **Evaluation**: first matching row, top to bottom

| # | Condition | fetch |
|---|---|---|
| 1 | the address cannot be reached, its answer is not finished in time, or is not a success status | fail with `WEB_FETCH_FAILED` and the reason; never an empty page |
| 2 | the answer is HTML | the page as Markdown: `title` and `text` |
| 3 | the answer is other text | `text` as it is |
| 4 | otherwise | a file (PDF, office document, image) kept in the conversation's workspace as an upload is, and `file` names it; without a workspace, or larger than the limit, refused |

- **Also**: `url` is the last address after redirects, the one to cite. One call returns at most what the model's window
  allows; `nextOffset` is present while there is more and is the next call's `offset`. The time of a call and the size of an
  answer have a limit the deployment sets; text past the size limit is missing, and `cut` says so. The Markdown made
  from a page is limited as well, since a small page can be written to grow into a huge one.
- **Why**: a page is read in parts because one page can fill the window. A file is read through the extraction uploads
  already have rather than a second one.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/FetchWebTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/webpage/PageText.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### WS-A1 · `SearchWeb` is a built-in tool although it reaches an outside system
- **Applies to**: the agent's built-in tools, which otherwise handle only the workspace or the agent's own state
- **Rule**: `SearchWeb` and `FetchWeb` are the built-ins that reach outside, and both pass the audit an MCP tool call passes. Even when its backend is an MCP search tool, the
  agent calls `SearchWeb`, never that tool by its own name.
- **Why**: one tool keeps one contract (WS-C1) and one place for refusal, failure and grounding (WS-I2, WS-I5, WS-I6),
  whichever backend runs; an MCP search tool offered to the agent by its own name would hand each deployment a different contract.
  A provider search exists as a backend because some deployments refuse any new outside service.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-A2 · Through a gateway the language model and the search use different interfaces of one address
- **Applies to**: a gateway connection (WS-I3 row 2)
- **Rule**: the language model is called on the OpenAI-compatible interface while the search goes to the provider's
  native interface on the same address and key.
- **Why**: WS-C2 — search does not exist on the compatible interface, and the gateway routes both by the same key.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-A3 · An MCP search tool is called through `SearchWeb`, never by its own name
- **Applies to**: the MCP search tool the deployment's choice names
- **Rule**: `SearchWeb` calls it, and the agent's tool list leaves it out.
- **Why**: the operator's choice (WS-I7) is the activation, and the tool reaches the agent only through `SearchWeb`
  so that its result reads as WS-C1 says.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WS-A4 · `FetchWeb` is offered to the self-run agent only
- **Applies to**: a conversation on `claude` or `codex`
- **Rule**: `FetchWeb` is not offered there (AGH-I31), except in a conversation that has read a PC file, or whose turn can read one, or where a Group asks first before `SearchWeb` or `FetchWeb`: there it is offered while web search is on through the orchestrator's own search, and the orchestrator's own tool that opens addresses is off (PCF-I14).
- **Why**: each of them reads pages with a tool of its own, and two tools for one job make the model choose by wording. After a PC file was read an address has to be put to the person first, and so has every call a Group asks first, which only a tool of the relay can do, and the orchestrator's own tools are settled before the turn starts.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- A search service called over its own HTTP interface. One is reached by putting it behind an MCP Server and naming its
  tool (WS-C3).
- Searching through a gateway with a provider other than the language model's when the gateway needs another key.
- Limits on searches per question or per day, and the provider's charge per search.
- Reading a page as the person: signing in, sending their cookies, running the page's scripts.
- Fetching through an outbound HTTP proxy. The server connects to the address it judged (WS-I9); behind a proxy the proxy
  resolves the name, so the judgement would not hold.
