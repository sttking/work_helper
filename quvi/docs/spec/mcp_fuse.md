# mcp-fuse — Business Intent

> ID prefix: MF
> Related: ADR [m8qx2c](../adr/m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) (identity:
>   the person's consented token), ADR 0077 (surface split).
>   Implementation, usage and protocol details: `https://github.com/daquv-core/mcp-fuse`.

## 1. Purpose / Why

A business solution moving to MCP wants quvi-data's data surface (`ExecuteSql`, …) beside the MCP wrapping its
existing query and execution APIs (the execution MCP). Connected to an orchestrator (ChatGPT, Gemini, Claude, a customer's own)
separately, the two leave which tool to use when to the customer's prompt design. A solution must look to the orchestrator like
**one MCP with the tools mixed inside**.

mcp-fuse does that one thing; everything else (policy, masking, shaping, cache, LLM) is the backends' job. **Backends carry
no constraint beyond being a standard MCP server**: if the front proxy would force a backend (execution MCP, in-house gateway)
to change, mcp-fuse bears that cost. So it is a standard resource server to callers and a standard client to each backend.

It is a **separate server**, not a new surface in quvi-data, because (1) a solution's execution MCP is not quvi-data's: quvi-data's surfaces
carry only what quvi-data's own agents are given (the data surface its candidates, the operator surface an operator's tool
wiring, ADR fach2e); (2) it must also stand where there is an execution MCP and no QUVI; (3) "only merges" holds only for a
separate server.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| connected | The person holds a grant for the backend. |
| not connected | The person holds no grant for the backend. |
| unresponsive | The backend does not respond. |

### Actions

| Action | Meaning |
|---|---|
| merge | Combine the tool lists the backends return for the person into the one list the caller sees. |
| drop | Leave a backend's tool out of the merged list. |
| pass through | Forward a tool call's arguments and result unchanged. |
| verify | Check the caller's token to decide the person. |
| connect | As a standard MCP client, obtain the token a backend's authorization server issues for the person; the result is a grant. |
| guide | Tell the person how to connect a backend. |
| log | Write a log line; never bodies or tokens (MF-I2). |
| expose | A backend offers a tool in its tool list. |

### Other terms

- **mcp-fuse**: the relay server showing several MCP servers (backends) as one; a separate repo (`daquv-core/mcp-fuse`)
  deployed and versioned apart from QUVI. **Unrelated to the MCP Gateway screen (Tool Policy, call records)**; names not mixed.
- **backend**: an MCP server mcp-fuse merges: quvi-data's data surface or an execution MCP.
- **execution MCP**: an MCP server a customer or solution vendor builds from its existing business APIs. QUVI does not build it.
- **grant**: what one person allowed mcp-fuse for one backend: the tokens that backend's authorization server issued to
  mcp-fuse for that person.

## 3. Invariants

#### MF-I1 · mcp-fuse only merges
- **Applies to**: mcp-fuse's scope
- **Rule**: no policy, masking, result shaping, understanding of tool meaning, cache, retry policy or LLM. Feature
  requests go back to the backend side.
- **Why**: only within this scope can a customer confirm in code that mcp-fuse does not read bodies, and the server stays a
  manageable size.

<!-- generated: spec-links — do not edit -->
- **Code**: `docs/spec/mcp_fuse.md`
- **Tests**: none
<!-- /generated -->

#### MF-I2 · Arguments and results pass unchanged; bodies and tokens are never recorded
- **Applies to**: every tool call and every log line
- **Rule**: pass through arguments and results. Logs hold only tool name, backend, latency and status.
- **Why**: logs and traces are customer data.

<!-- generated: spec-links — do not edit -->
- **Code**: `docs/spec/mcp_fuse.md`
- **Tests**: none
<!-- /generated -->

#### MF-I3 · mcp-fuse never passes a token on
- **Applies to**: the caller's token and every call to a backend
- **Rule**:
  - the caller's token must have mcp-fuse as audience; it is used only to verify and sent to no backend
  - per backend, mcp-fuse uses the grant: the token **that backend's authorization server issued for that person**
  - when the caller logs in at quvi-data's authorization server, quvi-data issues the token with mcp-fuse's URL as audience and
    mcp-fuse verifies it by introspection (MSF-IA8, MSF-IA9)
- **Why**: the MCP authorization spec lets a server accept only tokens with itself as audience and neither accept nor
  forward others (no token passthrough). A standard backend rejects a forwarded caller token; one that accepts it becomes a
  confused deputy.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthFrontResource` · `McpOAuthServer#introspect` · `McpOAuthServer#refresh` · `McpOAuthServer#verifyAccess`
- **Tests**: `McpOAuthFrontResourceTest` · `McpServerDataPlaneBoundaryTest`
<!-- /generated -->

#### MF-I4 · A backend receives only what a standard MCP client sends
- **Applies to**: every request to a backend
- **Rule**: no caller header is copied and no `X-Forwarded-*` is added; only a request id for matching logs is added.
  mcp-fuse opens and manages backend sessions itself and gives the caller none of them.
- **Why**: a front proxy's presence must not change a backend's behaviour. The in-house gateway reads `X-Forwarded-For` as
  the public path and blocks `/mcp`.

<!-- generated: spec-links — do not edit -->
- **Code**: `docs/spec/mcp_fuse.md`
- **Tests**: none
<!-- /generated -->

#### MF-I5 · Tool names never change
- **When**: mcp-fuse merges the tool lists (`ExecuteSql` shows as `ExecuteSql`)
- **If all**:
  - two backends expose the same tool name
- **Then**: the backend earlier in configuration keeps the name; drop the later one's tool; log the overlap
- **Otherwise**: merge the tool under its own name
- **See**: MC-I2 (same reason)
- **Why**: renaming affects the orchestrator's prompts and tool choice. Lists are per person, so overlaps are unknown at
  startup, and dropping both would remove a healthy tool for an unrelated backend.

<!-- generated: spec-links — do not edit -->
- **Code**: `docs/spec/mcp_fuse.md`
- **Tests**: none
<!-- /generated -->

#### MF-I6 · Backends decide per-person exposure; a person sees only connected backends
- **When**: mcp-fuse merges a person's tool list
- **If all**:
  - the backend is connected for the person
- **Then**: merge the list that backend returns for the person's token; mcp-fuse adds no filter
- **Otherwise**: the backend is absent from the person's list; guide the person to connect it
- **Also**: no stored result is shared across persons.
- **Why**: filtering is not merging (MF-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `docs/spec/mcp_fuse.md`
- **Tests**: none
<!-- /generated -->

#### MF-I7 · One backend's failure does not block the other tools
- **When**: mcp-fuse merges a tool list
- **If all**:
  - the backend is unresponsive
- **Then**: drop only that backend's tools; log the reason
- **Otherwise**: merge its tools
- **Why**: an unrelated backend's outage must not take healthy tools away.

<!-- generated: spec-links — do not edit -->
- **Code**: `docs/spec/mcp_fuse.md`
- **Tests**: none
<!-- /generated -->

#### MF-I8 · Whoever exposes a tool is responsible for its result
- **Applies to**: every tool result
- **Rule**: quvi-data masks its tools' results before they leave (`display_masking.md`); the execution MCP owns its tools'
  permissions and masking.
- **Why**: mcp-fuse does not know the content (MF-I1), so it cannot be responsible for it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService` · `Nl2sqlResponse#forDisplay` · `Nl2sqlResultRowsService#page`
- **Tests**: `EvalFailureReasonCarriesNoMaskedValueTest` · `McpDataEndpointServiceTest`
<!-- /generated -->

#### MF-I9 · quvi-data is just one backend
- **Applies to**: how mcp-fuse reaches quvi-data
- **Rule**: mcp-fuse calls quvi-data's existing MCP surfaces as a plain client, like any backend. quvi-data holds no composite surface.
  Those surfaces serve the `initialize`-based revisions and the stateless `2026-07-28` revision side by side, chosen per
  request (MSF-T7), so mcp-fuse may speak either to quvi-data, whichever it speaks to other backends. On the stateless revision
  quvi-data takes only the person's access token, and what continues across calls (`cursor`, `suggestionGroup`) is a handle in
  a tool result that the next call carries back as an argument (MSF-I13): mcp-fuse passes both through unchanged and keeps
  nothing for quvi-data between requests.
- **Why**: merging backends is mcp-fuse's one job; a composite surface inside quvi-data would be a second mcp-fuse.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#callTool` · `McpOAuthServer#acceptsResource` · `McpSurface`
- **Tests**: `McpSurfacePathsTest`
<!-- /generated -->

#### MF-I10 · quvi-data handles queries; an execution MCP's query tool is the exception
- **Applies to**: where a query tool lives
- **If all**:
  - the query is called very often
  - it is fixed SQL optimized for speed
  - it must be offered in exactly that form
- **Then**: the execution MCP may expose a dedicated tool for it
- **Otherwise**: quvi-data handles the query; the execution MCP does not expose one
- **Why**: the same query in two places is hard for the orchestrator to choose between, and a query tool is a burden the
  solution side must maintain and verify.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#callTool`
- **Tests**: none
<!-- /generated -->

#### MF-I11 · An independent deployment unit; its only persistent state is the encrypted grant file
- **Applies to**: deployment and state
- **Rule**: one configuration file, no DB, a container or single binary, deployable air-gapped. Grants are kept encrypted in
  a file; if it is lost, people connect again, and nothing else relies on it. One instance. Versioned independently of QUVI's
  release lines; never deployed as a WAR.
- **Why**: it must stand wherever there is a backend to merge, quvi-data or not (§1).

<!-- generated: spec-links — do not edit -->
- **Code**: `docs/spec/mcp_fuse.md`
- **Tests**: none
<!-- /generated -->

## 4. Intended asymmetries / exceptions

#### MF-A1 · quvi-data is connected once, like any other backend
- **Applies to**: the grant for quvi-data
- **Rule**: quvi-data is the front's authorization server too, so token exchange could replace a second consent; that is an
  optimization, not a requirement on backends.
- **See**: MF-I9
- **Why**: backends carry no constraint beyond being a standard MCP server (§1).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthServer#authorizationServerMetadata` · `McpOAuthServer#register` · `McpOAuthServer#validateAuthorize`
- **Tests**: `McpOAuthFrontResourceTest`
<!-- /generated -->

## 5. Out of scope

- Policy, masking, result transformation, cache, retry policy, LLM: MF-I1.
- Issuing the caller's token: the authorization server's job (quvi-data's or the customer IdP's). mcp-fuse only verifies it.
- Protocol-level behaviour (session, handshake, stream handling): follows MCP spec revisions; the mcp-fuse repo's documents
  are canonical.
- Building an execution MCP: the customer's or solution vendor's asset.

## Appendix

### Open questions

- **Accepting a customer IdP's token directly.** ADR m8qx2c defers it until a customer asks.
- **How to guide.** Today each not-connected backend's link goes in `initialize`'s instructions. URL-mode elicitation
  (spec 2025-11-25) is a server-to-client request needing a response stream, state and a client capability. Decided by which
  request carries it and how many clients support it.
- **Redundancy.** Grants and in-flight connections live in the instance, hence one instance. Whether redundancy is needed,
  and then where grants live, is undecided.
- **Publication and licence.** Public repo or not, which org, which licence: awaits a company decision.
- **Air-gap shipping.** An image tar is assumed, unsettled.
