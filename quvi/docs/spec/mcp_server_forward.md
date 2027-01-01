# MCP Server (Forward) — Business Intent

> ID prefix: MSF
> Related: `mcp_client.md` (the opposite axis: quvi-data as MCP client), ADR [`0051`](../adr/0051-mcp-session-to-explicit-state-handle.md),
>   ADR 0077 (surfaces by path), ADR [`m8qx2c`](../adr/m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) (identity is the person's token),
>   ADR [`fach2e`](../adr/fach2e-the-operator-surface-offers-every-tool-quvibot-is-given.md) (the operator surface offers every operator tool; now the operator tools' half of the one door).

## 1. Purpose / Why

quvi-data holds the Semantic Layer and runs the SQL an agent writes. This domain is the "forward" axis: quvi-data becomes a
**server** that offers its capabilities outward over the standard protocol **MCP** (Model Context Protocol).
The motive is the asymmetry of air-gap topology: the egress path out of a quvi site is closed, but the inbound
path from a worker's machine to the site is often open (ssh tunnel, browser proxy). So **the brain that judges
(the model) is outside, on the worker's frontier model, and the hands that act (tool execution) are inside, in
quvi-data.** The concrete driver: an air-gapped deployment's local small language model (SLM) could not handle
the context-heavy debugging tools among the operator tools (`GetWorkflowTrace`, `GetLog`); exposing them to an outside frontier
agent (Claude Code and the like) frees them.

Two planes are offered. The **management plane** operates quvi-data itself (Semantic Layer edits, debugging, context
management; §3–§7). The **data plane** is the door through which an outside orchestrator gets data
(§8). On every surface identity is an access token a person consented to (§8b). This is not the retired reverse queue
(`proxy.md` §5), where an outside orchestrator long-polled for SQL jobs; here the outside model calls quvi-data's tools
directly.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| main pin | The session's Branch pin points at main, the deployed active Version. Reads only; no Branch exists for it yet. |
| Branch pin | The pin points at a non-main ACTIVE Branch of the same Universe. |
| gone pin | The pinned Branch was merged, closed or deleted by an operator. |
| stale pin | The pinned Version belongs to another Universe than the session's. |

### Actions

| Action | Meaning |
|---|---|
| pin | Bind a value (person, Branch, surface) to the MCP session. |
| fork | Create a non-main working Branch from main, named with the `mcp-` prefix so an operator can tell its origin. |
| promote | Replace a main pin with the Branch just forked **and** record it in the channel pointer; or, when the channel pointer already names a Branch, replace it with that Branch and fork nothing. |
| switch | Move the Branch pin **and** the channel pointer to another Branch. Only a person does it: the `branch` prompt, or the person's accepted answer to the Versions card of `EditVersions` `switchBranch`. |
| expose | List a tool in `tools/list` and accept `tools/call` for it. |
| hide | Take a candidate tool off a surface: it is not listed and a call to it is refused, whoever asks (MSF-ID13). |
| drop | Leave a tool out of a surface's candidates altogether: it is not listed, a call to it is a call to an unknown tool, and MCP Gateway has no row for it (MSF-I14). |
| advertise | Declare a capability or field in the `initialize` response or in metadata. |
| refuse | Answer with an HTTP error (400 a Branch the URL may not name, MSF-ID15; 401 authentication, 404 unknown session, 405 no stream) and do nothing else. |
| fail the call | Return a tool result with `isError`; the request itself succeeds. |
| fail the list | Answer `tools/list` with a JSON-RPC error whose message carries the reason. |
| close | Delete the MCP session; its stream closes with it. |
| show | Return records in a read tool's result. |
| mark | Add a field to an answer that tells the caller something about the result. |
| register | Store a Data Endpoint for the caller. |
| call | Run a Data Endpoint's sentence and return its rows, or for a write, run it as the caller and return the rows it changed (MSF-IR10). |
| change | Update or delete a Data Endpoint. |
| share | Widen a Data Endpoint's visibility (PERSONAL, USERS, UNIVERSE, as `report.md` names them) so that people other than its owner may call and list it (MSF-IR11). |
| unshare | Return a Data Endpoint's visibility to PERSONAL. |
| serve statelessly | Answer a request under the stateless revision: no session is looked up or issued (MSF-T7, MSF-I13). |
| ask the person | Answer a tool call with `input_required`: a form elicitation the client puts to its user, and a signed `requestState` the retry carries back (MSF-C8). |
| apply | Run, as the person who answered, what the console's own apply path runs. |
| write | Run a screen tool that writes, once, as the person who approved it (MSF-SC6). |
| raise | Return a confirmation card instead of running the op: nothing is written, and the op runs only when a person applies the card (MSF-C16). |
| reject | Answer a tool call with the failure shape (`success` false and an error code, MSF-C13) and write nothing. |
| echo | Put into a result the stored value the call's arguments were compared with, so the caller sees what it is against. |
| omit | Leave a group out of a result, and out of the message that describes it, when it holds nothing. |
| leave in the queue | Store a Suggestion in the Suggestion queue for a person to judge later (`suggestion.md`); nothing else is written. |

### Surfaces

| Surface | Path | Plane | Versioned by Branch | `serverInfo.name` |
|---|---|---|---|---|
| ONE (the one door) | `/mcp/data`, and its alias `/mcp` | data and management in one list (§8j) | yes | `quvi-data` |
| DATA | the same paths, for a connection whose URL names a Branch (MSF-ID15) | data, with Data Endpoint tools (§8a) | no; a connection may name one to read (MSF-ID15) | `quvi-data` |

A connection stands on ONE or on DATA. The tools of ONE come in two **halves**: the data half (§8 and the sections that
add to it) and **BOT**, the operator tools' half (§3–§7). BOT is not a surface a connection opens: it names the operator tools,
as the door lists them to a person whose roles carry them. The `serverInfo.name` is `quvi-data` on both surfaces.
It is also the data half's prefix in Tool Policy and the OAuth scope name; the operator tools' half keeps its own prefix `quvi`, so
a policy written for it holds as it was (MSF-OD3).

### Other terms

- **Surface**: the tool catalog a connection is served. Narrower than `ui_ux.md`'s surfaces (external API, agent
  tool, screen, slash command): this is a catalog unit inside agent tool. A client registers the door as one server in
  its configuration. Whether its target is versioned by Branch (MSF-I10) hangs on it.
- **Branch-reading connection**: a data connection whose URL names a Branch to read (`?branch=<Branch name>`). It reads
  that Branch's Version and writes nothing (MSF-ID15, MSF-ID16); unlike a Branch pin, nobody moves it.
- **Operators and users on one door**: the door serves every signed-in person, with an access token as the only identity.
  The operator tools reach the operators who work with frontier agents on their machines, tool by tool by role (MSF-OD2).
  Same line as web_quvi's admin part and chat part.
- **Management plane / data plane**: the forward surfaces for operating quvi-data (Semantic Layer writes, debugging
  reads, context management) / for an outside orchestrator to get data (the query agent's tools, the
  Data Endpoint tools).
- **Screen tool**: a tool of the data surface meant for a screen to call, as the person looking at it, and that a host
  does not offer its model (§8f). The list marks it app-only: `_meta.ui.visibility` is `["app"]`, the MCP Apps convention.
- **Frontier agent**: an outside model or agent on a worker's machine (Claude Code and the like) consuming quvi-data's
  management tools as an MCP client. To quvi-data it acts as the person whose access token it holds.
- **Access token**: an OAuth token a person consented to give an MCP client; the only identity on the door (§8b).
  quvi-data is the authorization server; web_quvi's login confirms the person.
- **Operator tool catalog**: the management tools the agent already has (seed `tools.yaml`, `defaultIn:[QUVI_BOT]`). Each
  is one op plus JSON schema plus agent-facing description, so it is already MCP-ready; the door
  re-exposes it nearly 1:1.
- **MCP session**: MCP's first-class session (`initialize` plus `Mcp-Session-Id`), modeled here as a stateful
  session holding the surface's agent state (MSF-I4). Only the session revision has it.
- **Session revision / stateless revision**: the MCP protocol revisions the forward endpoint serves. The session revision
  (`2025-06-18` and `2025-03-26`) opens with `initialize` and carries `Mcp-Session-Id`. The stateless revision
  (`2026-07-28`) has no handshake, no session and no GET stream; every request carries its version, and the server
  answers each request on its own (MSF-T7).
- **Handle**: a value the server mints into a tool result and the client passes back as an ordinary tool argument, so
  that work continues across stateless-revision requests: `ExecuteSql`'s `cursor`, the Suggest
  tools' `suggestionGroup`. It carries what it continues and is signed for the person and surface it was issued to; the
  server keeps nothing between the requests (MSF-I13).
- **Channel pointer**: the MCP channel's own record, per (userId, universeId), of the Branch it last used. It is
  the source of Branch continuity; the session pin is its copy (MSF-I2). Distinct from the operator console's
  Branch pointer.
- **Auto-branch**: when a management write is tried on main, a non-main working Branch is created or reused. The
  agent paths (the console conversation, MCP) do it silently: the agent is meant not to know Branches. The operator screen shows
  the name and asks at the same moment (`sl_version.md` §4 "branch at save"), because a person handles Branches
  and must see the change.
- **Version write guard**: the seam every write service passes, whatever the driver; it refuses writes aimed at main.

## 3. Decided shape

Each decision is settled in the cards it names.

- **D1/D2 — order**: the management plane goes first, the data plane after it (§8, ADR 0158).
- **D3 — surface granularity**: the whole operator tool catalog, re-exposed 1:1 (MSF-I9, MSF-C2).
- **D4 — auto-branch**: the MCP entry point reproduces auto-fork whoever the caller is (MSF-I2).
- **D5 — session**: (a) a stateful MCP-session adapter that shares the operator's Branch (MSF-I4). The stateless
  revision keeps no state between requests: what continues rides on handles, and the Branch is read from the channel
  pointer on every request (MSF-I13).
- **D6-management — auth**: an access token on every revision and nothing else (MSF-OD2, MSF-I8, MSF-I13).
- **D-common.1 — transport/SDK**: no SDK; raw JSON-RPC 2.0 over HTTP POST (MSF-T1, MSF-T2, MSF-I11).
- **D-common.2 — location**: the MCP server lives in quvi-data behind a reverse proxy (MSF-I7).
- **D-common.3 — protocol revisions**: one endpoint serves the session revision and the stateless revision side by side,
  chosen per request (MSF-T7, MSF-I13).

## 4. Invariants

Scope: MSF-I1, MSF-I2, MSF-I9 and MSF-I15 apply to the Branch-versioned surface (ONE); MSF-I4 applies to its sessions; MSF-I6,
MSF-I7, MSF-I8, MSF-I10, MSF-I11, MSF-I12, MSF-I13 and MSF-I16 apply to every surface. DATA's counterparts are in §8, and §8a adds
the Data Endpoint tools.

#### MSF-I1 · Management writes never land directly on main
- **Applies to**: every MCP management write (Semantic Layer, context edits)
- **Rule**: the write goes through a non-main working Branch, never directly to main. Safety comes from the
  version write guard, which refuses a write aimed at main whatever the driver; MCP reuses that seam and keeps no
  per-channel copy.
- **See**: MSF-A1 (auto-branch is convenience, this is safety)
- **Why**: integrity of the deployed Semantic Layer.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchWriteTools` · `McpServerToolService#resolveVersionId` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `McpSessionBranchPinTest` · `VersionWriteGuardStatusTableTest`
<!-- /generated -->

#### MSF-I2 · The session pins a Branch at initialize; afterwards only an explicit switch moves it
- **Applies to**: Branch resolution on the operator tools' half of the one door. The MCP entry point is the frontier agent's executor, so it
  owns the Branch: on the console the server-side agent opens a Branch before it writes (SV-I27), but here the outside
  model calls tools directly and no executor is in the loop. It may open one first with `CreateBranch` (MSF-I9); when
  it does not, the first write opens one.
- **Evaluation**: first matching row, top to bottom

| # | Condition | pin | fork |
|---|---|---|---|
| 1 | `initialize`, and the channel pointer for (userId, universeId) names a Branch | that Branch | no |
| 2 | `initialize`, no pointer | main | no, so a read-only session leaves no stray Branch |
| 3 | `tools/call` **or** `tools/list` with a stale pin | unchanged; fail the call (`tools/list`: fail the list), no fallback to another Branch | no |
| 3a | `tools/call` with a gone pin | move to the current main, and clear the channel pointer when it still names the gone Branch; the result opens with a notice naming the Branch and how it went; then rows 4–5 apply | only by row 4 |
| 3b | `tools/list` with a gone pin | unchanged; the list is the current main's | no |
| 4 | `tools/call` that writes, **or** that raises a confirmation carrying a Version's values the client can put to the person (MSF-C8), on a main pin | promote: to the Branch the channel pointer names, else to the forked Branch | only when the channel pointer names no Branch (MSF-I1) |
| 5 | otherwise | unchanged: read and write use the same pin | no |

- **Also**:
  - Row 4 forks only once the dispatcher lets the write through, as on the console (SV-I27 row 3): a call that Tool
    Policy refuses writes nothing, so it leaves no Branch, the pin stays on main and the response carries no `branch`.
  - A confirmation carrying a Version's values forks when it is raised, as the console's agent opens a Branch before
    raising one: the confirmation then shows the Branch's values and the person's decision writes there. A declined
    confirmation leaves that Branch, as on the console. One the client cannot put to a person (MSF-C8 row 1) forks
    nothing, since nothing can be written from it; nor does one carrying only values outside the Version.
  - Row 4 reads the channel pointer again just before it forks, with forks taken one at a time per (person, Universe).
    When another request or session of the same account recorded a Branch there after this pin was taken, the write
    pins that Branch and forks nothing, on both revisions; its `branch` says `created: false` (MSF-I9). So two first
    writes arriving together land on one Branch, instead of one of them writing on a Branch the pointer no longer names
    and no reconnect finds. Within one instance only: across instances nothing makes them wait,
    and each can still fork, the pointer keeping the later one.
  - Rows 3a–3b exist because merging the Branch one works on is the normal end of the work: refusing the list there
    removes every tool, reads included, and the client shows "connected, 0 tools" with the reason dropped. Only a write
    could go wrong, and a write on the moved pin follows the main-pin rule (row 4): it forks from the current main and
    never lands on main or on a Branch the person did not pick. `tools/list` does not move the pin, so the move happens
    on a call whose result can carry the notice. The `branch` prompt run without a target moves a gone pin the same way
    and opens with the same notice.
  - A Branch frozen by an open Pull Request is neither gone nor stale: reads pass, and a write is refused by the write
    gate with how to resume.
  - `initialize` reads the channel pointer once. It **never reads the operator's console pointer**: that slot is
    the most recently updated one, which the operator never designated, so MCP would silently write on someone
    else's active Branch and would not find its own Branch on reconnect.
  - After `initialize`, `tools/call` never re-reads the operator's recent console session. Only a person changes the
    pin: the `branch` prompt (MSF-C5), or their accepted answer to the Versions card of `EditVersions` `switchBranch`.
  - The channel pointer is the source and the session pin is its copy. An MCP session can die at any time (idle TTL,
    client restart, server restart); on 404 the client silently sends a new `initialize` (MCP transport, Session
    Management: the server "MAY terminate the session at any time", the client "MUST start a new session"). The
    pointer lets a reconnect continue on the previous Branch.
  - One pointer per account, so **an account is used by one person**: if several share it, a reconnect inherits
    the Branch another of them moved to last (ADR 0jkuwi).
  - `universeId` is not chosen by the operator; it derives from the pinned userId, resolved like the console
    session's active Universe: the default coordinate of the Universe that user stands in.
  - The session resolves `universeId` at `initialize`, and every `tools/call` and `branch` prompt (MSF-C5) checks it
    again. When the person now stands in another Universe (moved by an admin, or reassigned at another login), the call
    fails without a fallback and the person reconnects: the pin and the channel pointer belong to the old Universe
    while the tool surface is built in the new one, and a silent move to the new Universe's pointer is as unobservable
    here as a Branch fallback (MSF-A6). The stateless revision resolves it on every request, so it never holds an old one.
- **Why**: when each write re-resolved the Branch from the latest console session, an operator switching Branch,
  starting or opening a conversation elsewhere made reads and writes in one MCP session hit different Branches
  (detail read on A, edit landing on B), and a measurement judged whatever the console showed at that moment. MCP has no
  persistent indication of the Branch, so a silent move is unobservable contamination, not a visible error. The console
  already keeps a persistent active Branch per conversation; the pin keeps "the session id holds" on the Branch axis for MCP too. A pin alone left session death open:
  each reconnect forked anew from main, splitting morning and afternoon work and growing Branches monotonically;
  the channel pointer closes that (ADR 0051 §1).

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#resolveMcpBranch` · `McpServerController#pinInitialBranch` · `McpServerToolService#resolveVersionId` · `McpSession#pinBranch`
- **Tests**: `BranchContextServiceTest` · `McpServerBranchPinFailureTest` · `McpServerBranchPromptTest` · `McpSessionBranchPinTest`
<!-- /generated -->

#### MSF-I4 · An MCP connection is a stateful session holding its surface's agent state (D5-a)
- **Applies to**: MCP sessions on the one door
- **Rule**:
  - The session lifecycle (`initialize` opens, `Mcp-Session-Id` names, end closes) belongs to the MCP session store;
    it does not borrow the console's thread-bound Branch context. The surface decides which state (the MSF-I10 axis):
    ONE holds the operator tools' state with the Branch pin beside the data state, DATA the data state alone.
  - The store maps `Mcp-Session-Id` to {pinned userId (the access token's person, MSF-OD2), the surface's agent state,
    the Branch pin (MSF-I2)}. Every `tools/call` sets the call's Branch, actor and request attributes on that state under the
    session lock, then dispatches, because each HTTP request may run on a different thread and thread-bound state
    does not survive.
  - **The operator tools keep no record of what the agent read.** Edits and deletes name their target and take no
    proof of reading (MSF-C15), so a silent re-`initialize` loses nothing that blocks editing. Losing the
    Branch, by contrast, is a silent malfunction (a fresh fork from main, writing somewhere else unnoticed), so the
    Branch's source is the channel pointer, not the session (MSF-I2).
  - **MCP neither reads nor writes the operator session's Branch pointer.** That slot is the most recently updated
    session, never designated (nondeterministic with several consoles open): writing it drags the console's active Branch
    away (against connection ownership, MSF-A5), and reading it makes MCP write on someone else's active
    Branch. No connection pulls another's active Branch, and none is pulled to it. MCP forks show in the Branch list by
    their `mcp-` prefix, so hand-over happens only by the operator's explicit choice.
  - **The channel pointer is a row of its own, apart from the console's sessions**, so the console's most-recent-session
    lookup and session list never see it. It belongs to its owner, the (userId, universeId) channel and not the MCP
    session: account deletion and Universe dissolution remove it, and an MCP session dying leaves it.
  - **The identity is pinned, not the role.** Each call re-reads that userId's role from the store to build the
    call's principal. If the person was deleted meanwhile, the token no longer stands for anyone: the next call has no
    identity and is answered 401, and so is the `initialize` that would reopen it.
  - This card is the session revision. A stateless-revision request holds no state between requests (MSF-I13).
- **Why**: auth and auto-branch continuity need per-session state. Reusing the principal built at connect time would
  let a revoked role live until the session ends, and since every call extends the TTL, that end never comes.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy` · `McpServerToolService#callTool` · `McpSession` · `McpSessionStore`
- **Tests**: `McpSessionBranchPinTest`
<!-- /generated -->

#### MSF-I6 · Identification contracts are external contracts; tool names are discovered
- **Applies to**: every tool exposed over MCP
- **Rule**: an exposed tool's identification contract (for example, an Expression identified by its `name`, as
  `EditExpression` takes it) is a stable contract outside clients depend on; an internal change breaks
  them. A tool's name is not: a client learns the names from `tools/list` when it connects, so a renamed tool is offered
  and run under its current name only, and a call under a former name is an unknown tool. The mirror of MC-I1: there the remote server is the source, here quvi-data
  provides it.
- **See**: CTX-A11 (former names are migrated, not run)
- **Why**: quvi-data cannot see or update the clients that rely on an identification value, but every client reads the
  names afresh from `tools/list`. Accepting a former name would keep a second name alive on the wire for no client
  that needs it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerToolService#listTools` · `McpServerToolService#offers` · `ToolName`
- **Tests**: none
<!-- /generated -->

#### MSF-I7 · The server lives in quvi-data; web_quvi and nginx only proxy, transparently (D-common.2)
- **Applies to**: placement of the MCP server and the inbound path
- **Rule**:
  - The server logic (JSON-RPC handler, catalog dispatch, auth, Branch) is in quvi-data. Inbound terminates at web_quvi or
    nginx and is proxied to quvi-data, which sits inside quvi-net and is never exposed directly.
  - The proxy is a **transparent pass-through**: the client's credential (`Authorization`) and `Mcp-Session-Id` pass both
    ways unchanged, no internal key is reissued, and a 401's
    `WWW-Authenticate` comes back intact; without it the client cannot find the authorization server to start
    consent. The existing upstream proxy of the console conversation reissues (browser session cookie to internal key), the opposite auth
    behavior; it is a topology precedent only. All verification machinery (token verifier, signing keys, stores) is in
    quvi-data, so web_quvi cannot and need not reimplement it.
  - Realization: web_quvi's MCP proxy (pure POST pass-through). nginx is unchanged, because the existing
    `location / → web-quvi` already sends `/mcp` there; no customer web server change, even as new surfaces add
    sub-paths.
  - The quvi-data endpoint is under context-path `/v3` (`/v3/mcp/…`), which can change in an operations or customer WAR,
    so quvi-data's path matching is context-path-agnostic (application-internal path); comparing the full request URI
    breaks.
  - The path list lives in **one matcher** (new surfaces widen only it), because two strategies use it for opposite
    ends: the MCP token strategy "matched means mine", the API key auth strategy "matched means step aside"
    (MSF-I8). Two copies drift, and a new endpoint then silently passes the delegated header as an identity. ⛔ **No `/mcp/**`
    wildcard**: `/mcp/oauth/**` (client-side OAuth, `mcp_client.md`) is a sibling path, and catching it removes its
    auth. The list is explicit.
  - The proxy builds the target path from an allowlist rather than forwarding the request path, so no arbitrary
    upstream path opens.
- **Why**: with quvi-data the sole verifier there is no re-delegation and no duplicated auth.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyAuthenticationStrategy` · `McpServer#ENDPOINT_MATCHER`
- **Tests**: `McpServerEndpointMatcherTest`
<!-- /generated -->

#### MSF-I8 · No MCP path authenticates with an api key plus `X-Quvi-User-Id`
- **Applies to**: every MCP path
- **Rule**: the API key auth strategy succeeds with a Bearer key plus `X-Quvi-User-Id` and no password; if it caught MCP
  requests, identity would stand with no person's consent. So it steps aside on every path the MCP matcher matches
  (MSF-I7). The access token strategy is first in the chain; a session id alone sets no identity, so a wrong or missing
  token cannot pass on one, and expiry and revocation bite from the next call.
- **Why**: a convenience strategy's success must not short-circuit a strong one.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyAuthenticationStrategy` · `McpOAuthAuthenticationStrategy` · `SessionAuthenticationStrategy`
- **Tests**: `McpServerBoundaryTest` · `McpServerDataPlaneBoundaryTest` · `McpServerEndpointMatcherTest`
<!-- /generated -->

#### MSF-I9 · The operator tools are the catalog as is; a Branch is picked by a prompt or by the person's answer to a card
- **Applies to**: the operator tools' half of the one door
- **Rule**:
  - The whole operator tool catalog is re-exposed granularly, 1:1, including `GetWorkflowTrace` and `GetLog`, the
    context-heavy tools an SLM could not use; freeing them is the point, and no coarse capability tools are needed.
  - MCP lacks the browser's channel UI: a standing indication of which Branch you are on and a way to pick one. That gap
    is filled **outside the agent's tool catalog**, because moving a conversation to another Branch is the human axis:
    in the browser too a person picks on the screen (SV-I28). This is UX-I7's second place: the human axis of a channel
    that cannot draw screens. Opening a new Branch from main is the agent's `CreateBranch`, as in the browser; on a main
    pin it moves the session's pin to the Branch it opened.
  - **The agent never moves the Branch by itself**: `EditVersions` `switchBranch` only raises the Versions card, and the
    person's accepted answer switches as the prompt does: the pin and the channel pointer move to the open Branch
    (Pull Request open included), and to main the pointer is cleared. A Branch closed or gone since the question moves
    nothing. The question says that every MCP connection of the account follows from its next call.
  - The window is MCP `prompts`: `prompts/list` advertises one prompt, `branch`, and the client exposes it as a slash
    command (Claude Code: `/mcp__<server>__<prompt>`). `initialize` must advertise `capabilities.prompts`. Its
    contract is MSF-C5.
  - **Every write response carries the Branch the write landed on**, the notice the browser's Branch indication gives: one
    text item `{"branch":{"name","versionId","created"}}` at the end of the write tool's `content`. `created` is true
    only when this write forked from main, and only then does guidance to continue with the `branch` prompt come with
    it. It goes on every write, not only on forks, because a reconnect silently inherits a Branch through the channel
    pointer (MSF-I2) without forking, and a session told only on forks would never learn where it writes. It goes on
    error responses when the handler failed right after a fork, since the Branch already exists. Read responses and
    handlers are untouched: this is adapter-layer work, and the browser already shows the Branch.
  - The `source` a read reports is decided by whether that Version is on the main line, not by whether a Branch pin
    exists; a main pin has a versionId too.
  - **No `resume` prompt.** MCP does not own the conversation (it is the client's, and quvi-data does not even store
    it), so only the Branch would remain, which is `branch`. Resuming a conversation is the client's job.
  - The prompt is unrelated to native-tool seed and agent links, so CTX-I12's wiring does not apply; a client learns
    its name from `prompts/list`, as it learns tool names (MSF-I6).
  - **Only the Branch-versioned surface (ONE) has the `branch` prompt** (MSF-I10), and lists it to a curation reader. DATA
    lists only the person's Starter Questions (MSF-DC5): it pins no Branch, so listing `branch` would show the client a
    slash command with nothing to act on.
- **Why**: channel differences are absorbed by a channel-specific adapter so the agent stays single; this applies it
  here at a prompt instead of a tool. MCP prompts are primitives a person invokes, so "Branch is human work" survives
  across the channel; a tool would eat agent context and blur the role boundary. That is why the adapter-layer Branch
  tools went (ADR 0051 §2).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController#initialize` · `McpServerPromptService` · `McpServerToolService#withBranch`
- **Tests**: `McpBotSurfaceWriteReadsTest` · `McpServerBoundaryTest` · `McpServerBranchPromptTest` · `McpServerSurfaceBoundaryTest` · `McpWriteBranchDisclosureTest`
<!-- /generated -->

#### MSF-I10 · A session is pinned to the surface it was opened on; every path serves the same door
- **Applies to**: every forward surface (§2 Surfaces)
- **Rule**:
  - **Two independent axes.** Whether the target is versioned by Branch: ONE's operator tools' half is (the Semantic Layer), so
    pin, fork, channel pointer and the `branch` prompt (MSF-I1, MSF-I2, MSF-I9) all apply to it; DATA pins no Branch of
    its own, so none of that machinery applies. A data connection may name a Branch on its URL instead, which nobody
    moves (MSF-ID15). And whether a tool is an operator tool or a data tool: the door lists both and carries each as its own
    half (MSF-OD3).
  - **Every surface branch is an explicit switch, never "else means the other surface".** A two-way conditional in
    catalog selection, session-state selection or `tools/call` dispatch lets a new surface constant silently inherit
    one surface's catalog or state.
  - **`/mcp` is an alias: the same handler mapping, not a redirect.** Client configuration lives on
    workers' machines and the server cannot move it, so the old path stays. The former operator surface's `/mcp/quvibot` is not an alias: it is no path of the door at all. A redirect would silently drop credentials
    (some HTTP stacks strip `Authorization` on a POST redirect), 301 and 302 downgrade the method to GET, and the proxy
    would have to rewrite a `Location` containing the context path.
  - **The surface is pinned into the session at `initialize`; a session id arriving for another surface is refused with
    404** (the client re-initializes, so it heals itself). The check compares surfaces, not path strings; otherwise a
    session opened on `/mcp` would be refused on `/mcp/data`.
  - **Each half is assembled from its own node and never takes the other's definitions**: the operator tools' half from the
    QUVI_BOT node's wiring as is, external MCP Servers' tools wired there included (MSF-C2), the data half from the
    SQL_AGENT node narrowed to its candidates (MSF-ID8). What a deployment keeps off either, it hides with Tool Policy
    (MSF-ID13).
- **Why**: each half has different valid machinery, and a list that let one half's definitions stand for the other's would
  carry contracts that fit only one (ADR 0077).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServer#surfaceOf` · `McpServerToolService#offers` · `McpSessionStore#get` · `McpSurface`
- **Tests**: `McpServerEndpointMatcherTest` · `McpServerSurfaceBoundaryTest` · `McpSessionOnAnotherSurfacesPathTest` · `McpSurfacePathsTest`
<!-- /generated -->

#### MSF-I11 · The receive stream (GET SSE) is an empty channel; its lifetime is set by the server, and opening one never triggers another
- **Applies to**: the server-to-client stream on every surface
- **Rule**:
  - Nothing travels on it but keepalive comments: there is no `notifications/*` to send, and `tools.listChanged` is
    not advertised. A surface's list can change (wiring, an external MCP Server's tools, Tool Policy), and the client
    reads it again when it connects.
  - **Off by default** (`quvi.mcp-server.stream-enabled`). When off, GET is refused with **405**, MCP's way of saying
    "this endpoint offers no SSE". **Never 404**: the client reads it as session expiry and re-initializes forever.
    This is a separate layer from server enablement (MSF-T5); a deployment that runs the server still turns the stream
    on separately. It goes on when real notifications exist; before that, unused long-lived connections only drag
    caps, reclamation and proxy pools along.
  - **No per-user count cap; opening a stream never touches other streams.** Count is bounded by reclamation, and the
    hard ceiling is web_quvi's stream-only connection pool (`app.http.mcp-stream-pool-max-connections`).
  - **Three reclamation paths, none relied on alone**: (a) a session quiet for more than `stream-idle-ms` is closed;
    (b) session expiry closes its stream; (c) a failed keepalive write. (c) is never the main path: a 12-byte comment
    written through a proxy keeps succeeding long after the peer is gone, so zombies would hold their place forever (no
    (c) event in a whole 66-second measurement window).
  - **(a)'s session clock (last access) is advanced by session lookup, including `ping` and
    `notifications/initialized`.** Idle clients mostly send `ping`; if it did not advance the clock, healthy clients
    would be cut as zombies and reopen, and the reconnect loop returns under another name. A new method handled without
    session lookup falls into the same trap. The diagnostic path (peek) must **not** advance it: logging that changes a
    session's lifetime hides the cause it logs.
  - **An open stream does not recheck the token.** The refusal comes on the next POST, and the session deleted
    then closes the stream too (b): only keepalives flow here, so there is no call to check a token on.
  - **The stateless revision has no receive stream.** A GET that declares that revision is refused with 405, whatever
    the stream setting, and its replacement, `subscriptions/listen`, is not offered: there is still nothing to send.
- **Why**: both cap forms failed. Eviction (close the oldest when over) is gain-1 feedback (evict, reconnect, evict) with
  no damping, so demand that once exceeded the cap never recovered (one customer PoC: reconnects once per second
  forever, request time a uniform 3.1 s = cap 3 / open rate 0.95/s). Refusal (429) stopped the loop but left legitimate
  long-lived sessions without a place (nine or more sessions alive for one user on one surface in the same deployment).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController#openStream` · `McpServerStreamStore` · `McpSessionStore#get`
- **Tests**: `McpOneDoorStreamGateTest` · `McpServerStatelessBoundaryTest` · `McpServerStreamGateTest` · `McpServerStreamIdleReclaimTest` · `McpServerStreamLifecycleTest` · `McpServerStreamReconnectLoopTest` · `McpUserSurfaceIdentityTest`
<!-- /generated -->

#### MSF-I12 · Deferring tool definitions is the client's job; the server advertises every tool and says in `instructions` what the surface does
- **Applies to**: `initialize` and `tools/list` on every surface
- **Rule**: clients with many tools hold back definitions per server and expand them when needed (LLM API tool search,
  Claude Code); the model first sees only the server name and `instructions`, and a surface with empty `instructions`
  is never picked. So `initialize` (and `server/discover` on the stateless revision, MSF-T7) carries `instructions` on
  **every** surface: what the server does and the first order to keep; per-tool descriptions stay in `tools/list`. The
  server does not narrow a surface further. quvi-data's
  internal agent defers its own tools (PL-I11), but that is where quvi-data is the client; a server hiding tools behind meta tools (search, expand, run) double-defers in deferring
  clients and hides the tool names a client discovers from `tools/list` (MSF-I6).
- **Why**: the door is one server to the client, so its `instructions` are what the model sees of it before it expands
  anything; the operator tools' guidance moved into a skill (MSF-OD5) so that a client that cannot defer does not pay for it on every turn.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#instructionsOf` · `McpServer#INSTRUCTIONS_BOT` · `McpServerController#initialize` · `McpSurface`
- **Tests**: `McpServerBoundaryTest` · `McpServerDataPlaneBoundaryTest` · `McpServerSurfaceBoundaryTest`
<!-- /generated -->

#### MSF-I13 · A stateless request stands on its access token; what continues across requests rides on handles
- **Applies to**: every stateless-revision request (MSF-T7), on every surface
- **Rule**:
  - Identity stands on this request's access token alone (§8b). `Mcp-Session-Id` is ignored and never issued, so a session
    id left over from the session revision sets none either. Without a valid token the answer is 401 with the
    `WWW-Authenticate` challenge (MSF-T3), so the client runs OAuth. The operator tools are filtered by this request's roles
    as on the session revision (MSF-OD2).
  - The server keeps no state between requests. The state a call needs (the surface's agent state) is made for that
    request and dropped with it.
  - The Branch pin (ONE) is read from the channel pointer on every request (MSF-I2 rows 1–2). It then behaves as the
    session pin for that request: a write on a main pin promotes as MSF-I2 row 4 says, a gone pin moves to main (MSF-I2 row
    3a), a stale pin fails the call without fallback (MSF-A6), and only a person switches, recording the pointer: the
    `branch` prompt, or the person's accepted answer to the Versions card of `EditVersions` `switchBranch`.
  - What a session held across calls is carried by a handle the tool returns and the client passes back:

| Tool | handle | carries | on this revision's list |
|---|---|---|---|
| `ExecuteSql` (both halves) | `cursor` | the statement and where the next page starts | `cursor` replaces `resultIndex` and `offset`; the description says how to read on |
| `SuggestAddEvalCase`, `SuggestEditEvalCase`, `SuggestDeleteEvalCase` (the operator tools' half) | `suggestionGroup` | the list the Suggestions are reviewed in | `suggestionGroup` is added |

  - A handle is signed and bound to the person and surface it was issued to, and lasts a day. A handle that is someone
    else's, altered, from another tool or expired is refused in the tool result, and the agent starts again without it.
  - Reading on with a `cursor` runs the statement again; nothing is cached between calls.
- **Why**: the revision removes the session so that no protocol state hangs between requests, and its answer for state a
  workflow needs is an explicit, server-minted handle passed as an ordinary tool argument (SEP-2567). State the server
  kept per person instead, found by who is calling, was hidden from the client, was lost on restart or on another
  instance, and made two clients of one person share result numbers. A handle that carries its own content needs no
  store, no expiry sweep and no instance affinity. The token is the only identity because a person's consent through OAuth is the identity this revision's
  clients already know how to obtain. Branch as a tool argument stays rejected for MSF-I9's reason; its source of truth
  is the channel pointer, so reading it each time loses nothing.
- **Also**: two first writes of one person arriving at the same moment on a main pin share one Branch, since the later
  one takes over the Branch the earlier one recorded in the channel pointer (MSF-I2 row 4); on separate instances each
  can still fork (Open questions).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy` · `McpServerController#stateless` · `McpServerController#statelessCall` · `McpStatelessHandles#finish` · `McpStatelessHandles#prepare` · `McpStatelessHandles#rewriteToolList`
- **Tests**: `ACursorReadsOnOnlyOnTheVersionItCameFromTest` · `McpServerStatelessBoundaryTest` · `McpStatelessHandlesTest`
<!-- /generated -->

#### MSF-I14 · The surfaces offer only the tools that run no LLM
- **Applies to**: each tool of both surfaces
- **If any**:
  - the tool runs the data agent or another LLM when called
- **Then**: drop it; the surface guide names no such tool
- **Otherwise**: keep it; no operator tool runs a model, so BOT, ONE's operator tools' half, has nothing to leave out
- **See**: DEP-D22 · MSF-ID13 (hiding, a different axis) · MSF-C2 · MSF-DC2 · MSF-EV1
- **Why**: the data surface is a deterministic tool surface with the agent loop on the client side: the client reads the
  schema and writes the SQL itself with the tools the surface offers. A tool left listed that runs a model would fail
  on a deployment with none, and a client plans with what it is shown. A tool never offered is not hidden: no Tool Policy
  can show it, and none has anything to bind (MSF-ID13).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#knows` · `McpGatewayService#surfaceCatalog` · `McpScreenToolService#offers` · `McpServer#instructionsOf` · `McpServerToolService#offers`
- **Tests**: `McpDataSurfaceWithoutLlmBootTest` · `McpLlmFreeSurfaceTest`
<!-- /generated -->

#### MSF-I15 · The operator tools work for curation readers and Access Admin and load only the tools their roles allow
- **Applies to**: who may use the operator tools, and which tools an MCP surface or a Suggestion apply carries
- **Evaluation**: first matching row, top to bottom, per tool, over the person's expanded roles (AR-I1)

| # | Condition | expose |
|---|---|---|
| 1 | the person holds neither a curation reader's role nor Access Admin | nothing: MCP lists none of the operator tools |
| 2 | the person holds Access Admin and no curation reader's role | the tools of the screens Access Admin opens only (AR-C5): the Resources setting pair, whose areas give it the permission settings, Users, Custom Roles and the Resources Version of the areas that record it (UX-C3), and the Audit Log read; nothing else |
| 3 | the tool raises the card that changes console settings (UX-C3) | the tool, to the roles that save on some area's screen only: Universe Admin, System Admin, Access Admin and a Semantic Layer level (the Starter Question screen saves with Editor); each setting area's own screen role and a Version's write guard are judged again on the call and on confirmation |
| 4 | the tool writes a Semantic Layer definition, context (prompts, tools, response formats, universe-owned custom context), a Document entry or another value of a Version (Training Examples, Decoding Rules), and the person holds no Semantic Layer level | its Suggest tool in its place, if it has one; otherwise nothing |
| 5 | the tool writes a Semantic Layer definition, context, a Document entry or another value of a Version | the tool |
| 6 | the tool reads, works in the conversation's own workspace, or leaves words (an Issue comment or Question, a Suggestion of any kind) | the tool |
| 7 | otherwise | the tool, to curators only — this row also takes a tool the product does not list and an MCP tool a deployment linked |

- **Also**:
  - a tool not exposed has neither definition nor handler: called by a name the model made up, it does not run.
  - a Suggest tool exposed in row 4 leaves a Suggestion whose source is the agent and whose author is the person; a
    Semantic Layer level applies it (SG-I14). Context edits are rows 4 and 5 because context changes with the definitions
    it cites (ACC-C7): a Universe Admin without a Semantic Layer level gets the Suggest tools, as for an Expression (a
    screen tool that takes setting areas stands beside its Suggest tool for those areas only, UX-C3). The
    call carries the person's authentication context, so the Version write guard checks the Semantic Layer
    Editor role on the tool path too: these rows keep the write tool from the model, and the guard is the second layer
    behind them.
  - the write services keep their own checks (Version write guard, Issue and Suggestion gates), so a misfiled tool
    still meets the server.
  - a tool whose `op`s fall in different rows is exposed by the row that lets the most people use it, and its handler
    judges each `op`'s row on the call: `EditIssues` loads for an Auditor for its comment and Question (row 6) and
    refuses them its draft, edit and reporter-answer `op`s (row 7).
  - Access Admin reaches the operator tools because its screens' operations are among them like every other (UX-I20) and a
    card runs with the confirming person's roles; row 2 keeps it to its own screens because who gives a role is kept apart
    from who works with it (AR-I1).
  - the settings card is loaded only for the roles that save settings on their screens: loaded for anyone else, every
    card it raised would be refused on confirmation.
  - `EditVersions`, the Versions card, is loaded for every curation reader, not by rows 4 and 5: its `switchBranch` op
    only moves the person's own working Branch to another open one, which anyone who converses may do, and a tool has one
    tier. Every other op is judged on the call against the role its version screen button takes (Semantic Layer Editor;
    Approver or Maintainer to revert main, create the first main or delete an earlier main commit) and refused before a
    card goes up, then judged again on confirmation. Its Pull Request ops — `reviewPullRequest`, `declinePullRequest`
    and `merge` of a Pull Request — keep row 7, as the three tools it folds had: an Auditor is refused them, and each
    is then judged by the Pull Request's own rules (review: a Semantic Layer Approver or Maintainer or an Owner of a
    Semantic Table it changes, never its proposer; decline: a Maintainer who did not propose it; merge: no review
    blocker left).
  - `EditTraining`, the Decision Training write, is loaded by row 7, not by rows 4 and 5. Its ops write the Version's
    Training Examples and are judged on the call against a Semantic Layer level, refused before anything is written or a
    card goes up, then judged again on confirmation (DN-C4).
  - `EditUniverses`, the Universes write, is loaded by row 7, as the five tools it folds were: every op is a card, and
    each op's role is the Universes screen's, judged on the call and again on confirmation — System Admin to assemble and
    dissolve; System Admin or that Universe's Universe Admin to rename; whoever assigns into that Universe to assign or
    set its Assignment Condition, a Universe Admin only into their own (assigning oneself, which is switching, System
    Admin only).
  - `GetLog` is a read the table does not give to every reader: the log ring holds every Universe's lines and no Universe
    narrows it, so the tool is loaded for a System Admin only (as the Slow Log screen is, AR-I1).
  - Resources Version has no tools of its own: each item is read and restored on the setting area that changes it
    (UX-C3), and a Universe's Assignment Condition, which no area holds, on the Universe tools. Its history is read by
    the roles the Resources Version screen opens to — Universe Admin, System Admin, Access Admin and Auditor — each
    seeing the items that screen shows them (RV-C8), also on an area whose settings they do not read; restoring is the
    area's operation, raised for the role that saves the area and judged again per item on confirmation (RV-C2).
  - a setting area's records and buttons (UX-C3) go to the people its screen admits, judged on the call, not by the
    table: Anomaly Watch's Detections are read by Universe Admin, System Admin and Auditor and reviewed by Universe Admin
    and System Admin (`anomaly_watch.md`), so a Semantic Layer level alone does neither; Query Guard's are read and
    pressed by a Universe Admin or System Admin only, the floor every Query Guard operator endpoint has (YJ-Q024) — its
    reads carry customer SQL text, so an Auditor does not get them either; Prospector's reads and recent Notifications
    are read by Universe Admins and System Admins only, as their screens.
  - `ReadAuditLog` is another such read: it is loaded only for the roles that read the Audit Log, with the lines that
    screen shows each of them (AU-C4); a Semantic Layer level alone does not read it.
- **See**: ISS-A5 (Auditor and Issues) · SG-I11 (who judges Suggestions) · MSF-OD2 (the door filters tool by tool)
- **Why**: the operator tools are how a Universe's Semantic Layer and its curation are worked, so the people doing that
  work need them and the Auditor reads the same records. Filtering the catalog was once refused because missing one tool
  leaks a write; treating every unlisted tool as a change makes a miss drop a tool from the Auditor instead (ADR e1p3a1).

<!-- generated: spec-links — do not edit -->
- **Code**: `ComponentFactory#buildBotToolSurface` · `SuggestEditHandler` · `SuggestionApplyService#apply` · `ToolAccess` · `quvi-data/src/main/resources/seed/prompts/quvi_bot.system.prompt`
- **Tests**: `ComponentFactoryTest` · `EditColumnLabelHandlerTest` · `ToolsFollowRolesTest`
<!-- /generated -->

#### MSF-I16 · An instance that did not open a session takes it over from its name
- **Applies to**: sessions of the session revision, on every surface, where more than one instance answers one address
- **Rule**:
  - `Mcp-Session-Id` is a signed name that carries what `initialize` settled: the session, its surface, whose it is (a
    hash of the person, not the id), the Universe, the Branch the URL named, the protocol revision and the client. An
    instance that does not hold the session sets it up again from the name and answers; the client notices nothing.
  - the name is no credential. The request's access token is judged first, as always, and a name of another person,
    surface, Universe or Branch is an unknown session (404), as is one whose signature is wrong or that is older than a day.
  - the working Branch is not in the name: it is read from the channel pointer (MSF-I2), so the Branch goes along.
  - results the first instance kept do not go along (DEP-A3). The new one numbers its results from a place the first
    cannot have reached, so an old number is not found instead of naming another result.
- **See**: DEP-D27 (when a session changes instance) · MSF-I13 (the stateless revision needs none of this)
- **Why**: a session lived in one JVM, so each deployment and each crash ended every connection, and clients that do not
  open a new session after a 404 stayed broken until a person reconnected. Sharing sessions through the database would
  write on every call to save something `initialize` settles once.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController` · `McpSessionStore#adopt` · `McpSessionStore#nameFor` · `McpSessionTicket`
- **Tests**: `AnotherInstanceTakesASessionOverTest`
<!-- /generated -->

## 5. Contracts

The operator tools' half of the one door. The data half's `initialize` and `tools/call` are in §8.2.

#### MSF-C1 · initialize opens the session
- **When**: an MCP client sends `initialize` on the one door
- **Rule**:
  - In order: verify the access token (MSF-OD2); issue `Mcp-Session-Id`, bound in the store to the pinned userId, Branch pin
    and the surface's agent state (MSF-I4); derive `universeId` from the pinned userId (MSF-I2); pin the Branch once
    (MSF-I2 rows 1–2). No role is measured at the door: the operator tools are filtered tool by tool (MSF-OD2).
  - Later calls re-read the pinned identity's role through the token each carries; a token whose person differs from the
    pinned one is refused (MSF-ID1).
  - The response carries **only the standard fields** `protocolVersion`, `capabilities`, `serverInfo`, `instructions`
    (MSF-I12). No non-standard field announcing the pin: clients show the LLM nothing of the `initialize` result but
    `instructions`. `capabilities` advertises `tools`, `resources` and the Skills extension (skills as
    resources, MSF-IC1), and `prompts`: without `prompts` the client never asks `prompts/list` and
    `/mcp__quvi-data__branch` never appears (MSF-I9). "Where am I writing" belongs to the `branch`
    prompt alone (ADR 0051 §5).
- **Why**: identity and Branch are fixed once, at the first call of the connection.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#resolveMcpBranch` · `McpServerController#initialize` · `McpServerController#pinInitialBranch` · `McpSessionStore#create`
- **Tests**: `McpServerBoundaryTest` · `McpServerSurfaceBoundaryTest`
<!-- /generated -->

#### MSF-C2 · tools/list returns every operator tool, less what the deployment hides
- **Applies to**: `tools/list` and `tools/call` of the operator tools on the one door
- **Rule**: return the operator tools given to the operator's agent (its node's wiring, narrowed by the operator's role as in
  the console) as MCP tool definitions (name, description, input schema, and the hints and output schema of MSF-C10),
  with **nothing synthesized**: Branch
  management is a prompt (MSF-I9). Names and schemas mirror the internal operator tool handler contracts 1:1; the schemas become
  external contracts and the names are discovered (MSF-I6).
  - **No list in code narrows this half.** A tool added to the operator tools is on it without a change here. What a deployment
    keeps off the surface, it hides or conditions with the tool's surface Tool Policy (MSF-ID13), never with code. No
    operator tool runs an LLM (MSF-I14).
  - **No tool on this surface is for a screen alone.** A screen reads through the same tools the agent uses: when it needs
    more than such a tool gives, that tool is widened or gains a preview, and no copy of it is marked app-only
    (`_meta.ui.visibility` `["app"]`).
  - A tool of an external MCP Server wired to the agent is on it too, under that person's grant to the server.
  - A tool that writes the Semantic Layer or a Version's values pins and forks as MSF-I2 says. `CreateBranch` on a main
    pin opens the named Branch and moves the session's pin to it (MSF-I9).
  - A tool that talks to the person works through the calling agent, which is the one talking to them:
    `AskUserQuestion` returns its questions to that agent instead of drawing them.
  - A tool whose effect is a decision a person makes in the console (a confirmation, judging a Suggestion, a Pull
    Request, an Issue, a Decision Training answer) asks that person through the client, and runs the console's own path
    on their answer (MSF-C8).
  - No tool runs Eval Cases: `EditEval` stops, deletes and imports (TI-I96), and an Eval Run is driven by the client
    call by call (MSF-EV1), with no job, no polling and no MCP-layer SSE. `ReadEval` view `status` is an independent read
    of recent run status, not in-flight polling.
  - **When the catalog cannot be assembled** (a stale pin, missing operator settings, any other failure), fail the
    list; never answer with an empty `tools` list. A stale pin carries the same guidance as `tools/call` (MSF-I2 row 3).
    A gone pin is not such a failure: the list is the current main's (MSF-I2 row 3b).
  - **A call to an operator tool that this person's surface does not carry fails the call with the reason**, never as an
    unknown tool, and is recorded as a refused call. The reason is the first that holds: the surface's Tool Policy
    refuses it (MSF-ID13), with that refusal; the person's role does not carry it (MSF-I15), naming the Suggest tool
    that stands in its place when one does; otherwise it is not wired to the Universe's node of the operator tools on the pinned
    Branch or main (CTX-I12), with the remedy: an operator turns it on for that node on the Agent screen, on a Branch,
    and merges it; a Branch behind main is rebased; then the client reconnects, since `tools.listChanged` is not
    advertised (MSF-I11).
- **Why**: the catalog is already MCP-ready (D3). A list kept in code for this surface alone made every new operator tool
  an MCP decision by whoever wrote the code, and the deployment could not undo it; whether a tool goes out is the
  deployment's call, and Tool Policy is where a deployment makes it. An empty list is a successful answer, so the client
  shows "connected, 0 tools", and neither the person nor the agent can tell a failure from a surface with nothing to
  offer. The surface offers every operator tool (UX-I4), so a deployment missing one must be visible: one answer for
  every missing tool left the caller unable to tell a role it lacks from wiring the deployment lacks, and only the
  latter is the operator's to fix. Policy and role come first because wiring lifts neither.
  A tool only a screen could call would let the screen see what the agent cannot, and a read the agent needs would then
  exist twice.

<!-- generated: spec-links — do not edit -->
- **Code**: `ComponentFactory#buildBotToolSurface` · `ComponentFactory#whyNotCarried` · `McpServerToolService#listTools` · `McpServerToolService#notOnSurface` · `McpServerToolService#offers`
- **Tests**: `ComponentFactoryTest` · `McpBotCatalogContractTest` · `McpCallToAToolNotOnTheSurfaceTest` · `McpOperatorSurfaceHasNoAppOnlyToolTest` · `McpServerBoundaryTest` · `McpServerStatelessBoundaryTest` · `McpServerSurfaceBoundaryTest` · `McpSessionBranchPinTest`
<!-- /generated -->

#### MSF-C3 · Both trace tools apply the same Universe check
- **Applies to**: `ListWorkflows` and `GetWorkflowTrace`, using the same reading the operator screen uses for "may this
  operator see this utterance"
- **Evaluation**: first matching row, top to bottom

| # | Condition | show |
|---|---|---|
| 1 | the caller is a curation reader and the Universe it stands in is unknown | none of others' utterances |
| 2 | the caller is a curation reader, System Admin included | utterances answered in the Universe the caller stands in |
| 3 | otherwise | the caller's own utterances only |

- **Also**: the *rendering* may differ from the screen (`web_integration.md`, admin trace view); the *judgment* is one.
  A System Admin reads another Universe's utterances by standing there, not by role.
- **See**: TR-I9 · TR-I16
- **Why**: Universe on the list alone would build a narrow door next to an open wide one: `GetWorkflowTrace` returns
  prompt, messages and results in full, the largest leak surface, so knowing one workflowId would open another
  Universe's utterance whole. Accepting egress whole (MSF-A2) is a deployment-boundary decision; this is Universe
  isolation inside a deployment, a different axis, and the former never justifies leaving the latter open.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetWorkflowTraceHandler` · `ListWorkflowsHandler` · `TraceReadService#authorizeWorkflowForAgent` · `TraceReadService#listWorkflowsForAgent`
- **Tests**: `GetWorkflowTraceScopeTest` · `TraceReadServiceAccessTest`
<!-- /generated -->

#### MSF-C4 · ListWorkflows is the entry to GetWorkflowTrace
- **Applies to**: `ListWorkflows` on the one door
- **Rule**: the list carries only **coordinates, time, terminal state, a truncated question, the review markers
  (`signals`) and, on a parent turn, the rows of its sub-runs (`subRuns`)**, never the body (prompt, messages, SQL,
  result), which stays `GetWorkflowTrace`'s. Visibility follows MSF-C3.
- **Also**: the review markers are the same ones the screen shows; they are what catches a wrong answer that ended
  successfully, which the terminal state cannot. A sub-run is dropped from the top-level rows (as on the screen), so the
  parent row carries it, or the agent cannot reach its `workflowId`. Both are judgments and coordinates, not body.
- **Why**: `GetWorkflowTrace` takes a `workflowId`, so without a list an outside agent reached no operations trace until a
  person fetched an id, and §1's motive stopped one step short. Leaving the body out keeps exposure from growing with
  the number of listed rows.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListWorkflowsHandler`
- **Tests**: `ListWorkflowsThinPayloadTest`
<!-- /generated -->

#### MSF-C5 · The `branch` prompt is the human's slash command
- **When**: `prompts/get` for `branch` on the one door (`prompts/list` lists `branch` with optional argument `target` to a curation reader, MSF-I9)
- **Evaluation**: first matching row, top to bottom

| # | Condition | fork | switch |
|---|---|---|---|
| 1 | no `target` | no | no: report the current Branch and the ACTIVE list |
| 2 | `target` is `new` | yes | to the new Branch |
| 3 | `target` is `main` | no | to main for reads, and clear the channel pointer, so the next write forks anew |
| 4 | otherwise | no | to the ACTIVE Branch of that name |

- **Also**:
  - The result sentence is returned as one `user` message, which the client injects into the conversation, so the agent
    knows the context afterwards. An unknown prompt name is `-32602`.
  - In row 4 a name is matched ignoring case, and an ACTIVE Branch written exactly as `target` wins. When none is
    written exactly so and several match ignoring case, nothing is switched and the reply names them as written, as for
    a Branch named on the URL (MSF-ID15).
  - A switch replies telling the agent to read again: values read on A may differ on B.
  - Row 1 marks Branches that are behind main, and when the current one is behind, it points to rebase and reconnect. A
    Branch runs on the wiring copied at its fork, so a tool merged into main later is absent from that Branch's
    `tools/list` until rebase. Rebase is not done here: conflicts may need a person's choice, so it belongs to the
    screens (the Semantic Layer's Branches, the console conversation screen). Reconnect is needed because the server
    does not advertise `tools.listChanged`, so the client keeps the list it got at connect.
- **Why**: a switch changes state, but it happens only when a person calls it explicitly; the agent cannot call prompts.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController#promptsGet` · `McpServerPromptService#getPrompt`
- **Tests**: `McpServerBoundaryTest` · `McpServerBranchPromptTest`
<!-- /generated -->

#### MSF-C6 · tools/call runs the management operation on the pinned Branch
- **When**: `tools/call` of an operator tool on the one door
- **Rule**: open the session store by `Mcp-Session-Id` and rehydrate the pinned identity, Branch pin and agent state
  (MSF-I4); dispatch the namespaced tool name and arguments to the matching operator tool handler. **The versionId comes only from
  the session pin**: a Branch pin is revalidated before use, and the rest is MSF-I2 rows 3–5. A write aimed at main is
  refused by the version write guard (MSF-I1). The result is a single JSON tool result (MSF-T1).
- **Why**: one resolution path for read, write and test keeps them on the same target.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerToolService#callTool` · `McpServerToolService#resolveVersionId` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `McpServerBoundaryTest` · `McpSessionBranchPinTest`
<!-- /generated -->

#### MSF-C7 · Ending the session detaches it and keeps the Branch
- **When**: an MCP session ends
- **Rule**: session detach clears the operator tools' session state. The operator's persistent working Branch stays, so the
  console can take it over (MSF-I4).
- **Why**: work done through MCP must outlive the connection.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#rememberMcpBranch` · `McpSessionStore#get` · `McpSessionStore#remove`
- **Tests**: none
<!-- /generated -->

#### MSF-C8 · What the console would ask a person, an MCP surface asks through the client
- **When**: an operator tool returns what the console would put to a person to decide — a
  confirmation (MSF-C16), a Suggestion to apply or dismiss, an Eval Case change to apply (MSF-C11), a Pull Request
  verdict, an Issue draft or edit, a Decision Training answer — **or** `ExecuteSql` on either surface returns a write to approve (SX-C6), **or** a Data Endpoint tool
  returns a saved write to approve (SX-C9), **or** a screen tool that writes is called
  (MSF-SC6)
- **Evaluation**: first matching row, top to bottom

| # | Condition | ask the person | apply |
|---|---|---|---|
| 1 | the request is not of the 2026-07-28 revision, **or** its `_meta` client capabilities declare no form elicitation | no: the tool's result, plus a line that nothing was written because this client cannot ask a person | no |
| 2 | the call carries no `requestState` | yes: one form elicitation with the decision's choices (and its free text) | no |
| 3 | the `requestState` fails its signature, names another person, another tool or other arguments, or expired (30 minutes) | no: fail the call | no |
| 3a | the person accepted a choice, and an accepted answer has already used this question's `requestState` | no: fail the call | no |
| 4 | the person did not accept, **or** picked the choice that writes nothing | no | no: the result says nothing was written |
| 5 | otherwise | no | yes, by the console's own path: the confirmation's apply, the Suggestion's apply or dismiss, an Eval Case card's apply, a Pull Request's review, decline or merge, an Issue's create or update |

- **Also**:
  - The round trip is MCP's Multi Round-Trip Requests: two plain POSTs, nothing held open, so a proxy that buffers or
    cuts streams does not stop it, and any instance can take the retry since the state rides in it.
  - A decision that writes a Version writes the session's Branch. A confirmation carrying a Version's values forked it
    when it was raised (MSF-I2 row 4); otherwise the decision takes it, forking from main at that moment as a first
    write does.
  - A retry with no answer is asked again, as the same question: its new `requestState` and the old one are used up
    together.
  - A `requestState` is used up by the first accepted answer, on whichever instance takes it — even when that answer
    picks the choice that writes nothing. An apply that is refused writes nothing and leaves it unused, so the person
    can answer again; one that fails on the server leaves it used, since what it wrote is not known.
  - The retry is judged by the surface's Tool Policy again, hidden flag included (MSF-ID13): a tool hidden or denied since the
    question fails the call as a first call would, and nothing is written.
  - The elicitation shows what the console shows — the values the apply writes and what goes with it (a merge's entries,
    conflicts and affected Eval Cases included) — so applying asks nothing more (MSF-C16). The tool's message is written
    to the agent and is not shown to the person; for a client that cannot ask it is dropped too, since it speaks of a
    console in front of the operator.
  - What the question says is UX-I28's. It goes out twice with the same content: as text in the elicitation's `message`, which is
    enough to decide by on a client that draws text only, and as data in its `_meta["com.daquv.quring/card"]` (`lead`, `says`,
    `rows`, `sections`, `warning`), which a client may draw as a table. The page of a secret card carries the same data. A choice
    field carries its titles in `enumNames`.
  - The question and the field titles are written in the language of the person who is asked: the screen language the client
    names in the request's `_meta["com.daquv.quring/ui-language"]`, else the person's choice, else the deployment's language (a call
    with no person uses the deployment's). Product vocabulary keeps its glossary spelling. The choice values are the same in every language, since the retry reads them back. The language is fixed
    when the question is first asked, so asking it again repeats the same words.
  - A Decision Training answer asks one choice per row, as the console's per-row pick; only the rows picked are
    written, and none picked writes nothing.
  - Several Suggestions one call left together (a deletion of several Eval Cases, one per case) are asked as one
    question; the answer applies or dismisses each in turn, and one refused is named in the result without undoing the
    others, since each Suggestion is judged on its own (SG-I12).
  - A confirmation that takes or shows a secret is never asked as a form: it opens as a page (MSF-C9).
  - The data surface asks only for a write — an `ExecuteSql` write, a VOC the user leaves with `RegisterVoc` (VOC-C12), or
    a screen tool's write (MSF-SC6); it runs the same round trip, with the same signing and one use, and its retry is
    judged by that surface's Tool Policy.
  - A write's elicitation shows its write breakdown and the SQL_BRIEF summary (QB-C12, QB-A5); its choices are approve
    and decline, with a free-text reason for declining. Approving runs the statement, as the person; row 1 runs nothing,
    since nothing executes unasked (SX-C6 row 5). Its `requestState` binds the statement as sent, so an answer runs only
    the text the person saw.
  - On the data surface a write is not even asked where row 1 holds: the tool learns before it runs that this client
    cannot ask and refuses the write, so the Audit Log never records an ask nobody saw (SX-C6 row 5).
  - A saved write is asked once over its life (SX-C9): when it is made or edited, with its write breakdown, SQL_BRIEF
    summary, declared parameters and result row cap — approving keeps it and runs nothing, declining deletes it. The
    question binds the endpoint, so an approval of a definition that an edit has replaced since is refused. A call of it
    is not asked (MSF-IR10).
- **Why**: a person, not the agent, decides these (MSF-C16, DN-I3, SX-C6); on a channel with no screen the client is the
  one in front of the person, and elicitation is how a server asks a person through it. A stream would not survive
  on-premises proxies, and the 2026-07-28 revision replaced server-initiated requests with this round trip. The state
  passes through the client, so it is signed and bound to the person and the call; and since a client that sends it
  twice — a retry by mistake, or a caller acting for the person — would otherwise run a create twice, it is used once.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentState#hasScreenForCards` · `McpDataAgentState#canAskPerson` · `McpDataPlaneService#runApprovedWrite` · `McpPersonDecision` · `McpServerController#statelessCall` · `McpServerToolService#branchForDecision` · `McpVocToolService`
- **Tests**: `McpCardSaysEverythingTest` · `McpDataSurfaceWriteDecisionTest` · `McpPersonDecisionLanguageTest` · `McpPersonDecisionTest` · `McpRegisterVocDecisionTest` · `McpScreenToolWriteDecisionTest` · `McpServerStatelessBoundaryTest` · `McpSessionBranchPinTest`
<!-- /generated -->

#### MSF-C9 · A card that takes or shows a secret opens as a QUVI page the client links to
- **When**: an operator tool returns a confirmation (MSF-C16) whose card has a secret field the person
  types (SEC-I8), **or** whose apply issues a secret shown to the person once (SEC-I9)
- **Evaluation**: first matching row, top to bottom

| # | Condition | ask the person | apply |
|---|---|---|---|
| 1 | the request is not of the 2026-07-28 revision, **or** its `_meta` client capabilities declare no URL-mode elicitation, **or** the card is too large for a link | no: the tool's result, plus a line that nothing was written because this client cannot open the card for the person | no |
| 2 | the call carries no `requestState` | yes: one URL-mode elicitation whose link opens the card on a QUVI page | no |
| 3 | the `requestState` fails as in MSF-C8 row 3 | no: fail the call | no |
| 4 | the page applied it | no | already done on the page: the result says it was applied and carries no secret |
| 5 | the page cancelled it | no | no: the result says nothing was written |
| 6 | the page's Apply is pressed and has not finished, or failed on the server | no | no: the result says to read the setting again before saying whether it was done |
| 7 | the person did not accept opening the link | no | no: the page is closed, so a later press writes nothing, and the result says nothing was written |
| 8 | otherwise | yes: the person accepted and has not pressed anything on the page yet, so the same link again, under the same `requestState` | no |

- **Also**:
  - The page shows the card as UX-I28 draws every card: the person types the secret into its input and presses Apply or
    Cancel there. Apply runs the card's own apply, as that person; a value the apply issues is shown on that page once.
  - The page's address `/quvi-bot/secret-card` is drawn by web_quvi or by quvi-web, and quvi-data answers both from the
    same card code. web_quvi reaches it at `/quvi-bot/secret-cards` as the signed-in person. quvi-web's agent reaches it
    at `/mcp/data/secret-cards` (read, `/apply`, `/cancel`) with that person's own MCP access token and nothing else: a
    delegation header or a login cookie names no one there, as at every address of the door (MSF-OD2).
  - The link carries the card as QUVI signed it, under a key of its own: who it is for, the call it applies and when
    it expires (MSF-C8's 30 minutes). It opens only for the person signed in as that person; anyone else learns
    nothing of what it holds.
  - The page's Apply or Cancel and the retry share MSF-C8's one use: whichever answers first decides, on any instance.
    A refused Apply writes nothing and leaves it unused, so the person can fix the value and press again; a server
    failure leaves it used.
  - The write happens on the page, not on the retry: the retry only reads what the page did. The call that raised the
    card was judged by the surface's Tool Policy and Guardrail; the page's press is judged as a console card's press,
    by the pressing person's roles (MSF-C16).
  - A card closed by row 7 is not called answered: its page, open already or opened now, says that it was closed in the
    conversation and that nothing was saved.
  - No secret is kept between the page and the retry: the page saves it in the request that carries it.
- **See**: MSF-C8 · SEC-I8 · SEC-I9 · UX-C3
- **Why**: a secret field and an issued secret are the person's, not the agent's, and the MCP client is a third party
  in front of the person: a form's answer passes through it, so a secret is never asked as one. A link carries no
  value, and the page that takes the value is QUVI's own, signed in as the person, so the value goes from the person's
  browser to QUVI only. Without this every registration that needs a secret stopped half done on MCP and finished on
  the console (ADR [qab9fz](../adr/qab9fz-on-mcp-a-secret-card-opens-as-a-quvi-page-the-client-links-to.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `ConfirmCardApplyService` · `McpPersonDecision#askOf` · `McpSecretCard` · `McpSecretCardController`
- **Tests**: `McpSecretCardTest` · `McpSecretCardTokenDoorTest`
<!-- /generated -->

#### MSF-C10 · The operator tools carry hints and schemas, and their results structured content
- **When**: `tools/list` or `tools/call` on the one door
- **If all**:
  - the tool is an operator tool, not an external MCP Server's (MSF-C2) or a data tool (MSF-OD3, MSF-OD7)
- **Then**: expose the tool with what it declares:
  - every operator tool on the list carries the MCP `annotations` it declares: `readOnlyHint` true only for a tool that
    writes nothing, false for one that writes only on a person's approval; a write states `destructiveHint`,
    `idempotentHint` and `openWorldHint` too.
  - every operator tool but one that answers in text (Skill) or in two shapes (the merged edit tool, MSF-OD6) carries an
    `outputSchema` on the list, and its successful result carries its JSON as `structuredContent` beside the unchanged
    `content`. The merged edit tool carries `structuredContent` in both its shapes and lists no `outputSchema`. That JSON is
    the one the text carries after everything else the door does to a result (MSF-T7 handles, the Branch notice and
    disclosure, the person's decision). A failed result (`isError`) and a result still asking the person carry none.
  - the schema admits every successful result the tool can return on this surface. The first matching case, top to bottom:
    1. the tool ran and wrote what it writes, or read: the tool's own result, the success envelope included (MSF-C13)
    2. the tool returned a card, and the client could not ask the person (MSF-C8): the card — the success envelope with
       `applied` false, or a `suggestion`; nothing was written
    3. the person decided on a card (MSF-C8, MSF-C9): the decision — `decidedBy`, `decision` and its `result`
    4. the person gave no answer: the decision with only `result`, the text the result carries
    5. the call named a setting area (UX-C3): the area's read (`view` or `views`) or its test (`area`); for area
       `settings`, the Settings screen's Version values (`version`) or the list of areas (`areas`)
    6. otherwise: the tool's own result
- **Otherwise**: a tool of an external MCP Server (MSF-C2) is listed and answered as it came.
- **Also**:
  - Cases 2 to 4 are in the schema of a tool whose result can be a card, and only of a write; case 5 only of a tool that
    takes a setting area. A schema is published only when every successful result the tool can return fits it.
  - The answer is the same for every client and every token issuer, as MSF-SC1.
- **See**: MSF-C2 · MSF-C8 · MSF-C9 · MSF-SC1 · MSF-OD7 · MSF-C13 · MSF-C16 · UX-C3
- **Why**: a screen that draws a tool's result (an App) needs the structure the text only describes, and a host
  that asks the person before each call needs to know which calls write. A schema the result does not always fit is
  worse than none: the host would reject a correct answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpBotToolResults` · `McpServerController#operatorTools` · `McpServerController#withStructuredContent` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `McpBotToolAnnotationsTest` · `McpBotToolResultsTest` · `McpOneDoorStructuredResultsTest` · `ResultsWithoutOtherTestsFitTheirSchemaTest`
<!-- /generated -->

#### MSF-C11 · An Eval Case suggestion on the one door is confirmed and applied where the person can be asked
- **When**: `SuggestAddEvalCase`, `SuggestEditEvalCase` or `SuggestDeleteEvalCase` is called on the one door
- **Evaluation**: first matching row, top to bottom

| # | Condition | leave in the queue | ask the person |
|---|---|---|---|
| 1 | the request cannot ask by form elicitation (MSF-C8 row 1) | yes | no |
| 2 | the person cannot apply an Eval Case change (not a System Admin, Universe Admin or Semantic Layer Editor) | yes | no |
| 3 | otherwise | no | yes: the console's card — the Eval Case, each field's current value → new value (a field going back to the global setting says so), the reason and the user's words — with apply or cancel |

- **Also**:
  - An accepted apply writes the session's Branch by the console card's own path (SG-A10): a new case registers as a
    card with no queue item does, Gold SQL run check included; a change re-reads the case's current values and writes
    only the fields that still change; a deletion deletes every case it names or none. The case is found again by its
    question, so a number that moved, or a Branch the decision forked from main (MSF-C8), still reaches the same case.
  - A cancelled or unanswered question writes nothing and leaves nothing in the queue. The round trip — signing, one
    use, the retry judged by the surface's Tool Policy — is MSF-C8's.
  - The tools' descriptions say they suggest; the agent reads what was decided in the result of the person's answer.
  - The answer is the same for every MCP client and every token issuer: what decides is whether the request can ask
    and the person's roles, never which client called.
- **See**: MSF-C8 · SG-A10 · SG-I13
- **Why**: a person who asked for the change in a conversation should not have to find it again in the queue and apply
  it a second time; the card already shows them what the queue's card would. A person who cannot apply, or a client
  that cannot show the card, still gets the queue, so the change waits for someone who can.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpPersonDecision` · `McpServerToolService#callTool` · `SuggestAddEvalCaseHandler` · `SuggestionApplyService#applyEvalCaseEdit` · `SuggestionApplyService#deleteEvalCases`
- **Tests**: `AnEvalCaseSuggestionOverMcpIsAppliedOnThePersonsConfirmTest` · `McpEvalCaseApplyOnConfirmTest`
<!-- /generated -->

#### MSF-C12 · Every tool handler follows one structure
- **Applies to**: every operator tool handler, whatever its domain
- **Rule**:
  - name match is case-insensitive.
  - handling has six steps:
    1. precondition check (versionId, RBAC, …) — a refusal because of the Version's state is `PRECONDITION_NOT_MET`;
       a refusal because of the caller's role or scope is `NOT_AUTHORIZED`
    2. argument field check — `MISSING_ARGUMENT` / `INVALID_ARGUMENT`
    3. entity resolution if needed — semantic identity, or a versionId-scoped lookup
    4. quvi-data core call — delegated to that domain's management service, which enforces versionId scope (blocks direct
       writes to main)
    5. change set assembly — edited / added / deleted
    6. success returned as a typed data record
  - a business exception inside the handler that the model can fix by changing its arguments becomes
    `INVALID_ARGUMENT`. A business exception with no status or a server-side status, and anything else, is not
    caught by the handler; the dispatcher answers it `INTERNAL_ERROR`.
  - the model never receives an exception — every failure reaches it as a response.
- **See**: MSF-C13 (the response shape) · MSF-C2 (an unknown or uncarried tool)
- **Why**: the model receives every failure as a response it can act on, never as an exception. A failure that changing
  the arguments cannot fix must not read as a bad argument, or the model retries it in vain.

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractToolHandler` · `ToolDispatcher#executeTool` · `ToolName#matches`
- **Tests**: `AddContextHandlerTest` · `DeleteContextHandlerTest` · `DocumentQueryCardHandlerTest` · `EditContextHandlerTest` · `ExecuteSqlUnfixableFailureIsNotSqlErrorTest` · `HandlerBusinessExceptionIsInvalidArgumentTest` · `WorkspaceFileToolsUnexpectedFailureTest`
<!-- /generated -->

#### MSF-C13 · Tool responses share one JSON shape
- **Applies to**: every response an operator tool handler returns to the model
- **Rule**:

  ```json
  // success
  {"success": true, "data": { ... typed record ... }}
  // failure
  {"success": false, "error": {"code": "ERROR_CODE", "message": "..."}}
  // batch (with per-item results)
  {"success": <overall>, "data": <summary>, "items": [...]}
  ```

  - Standard error codes: MISSING_ARGUMENT / INVALID_ARGUMENT / ARGS_PARSE_ERROR / PRECONDITION_NOT_MET / NOT_AUTHORIZED /
    AMBIGUOUS_MATCH / NO_OP_EDIT / NOT_CONFIGURED / TOOL_NOT_AVAILABLE / DUPLICATE_NAME / PROTECTED_RID / INTERNAL_ERROR / per domain
    (SQL_EXECUTION_ERROR / NL2SQL_FAILED and others).
  - Two successes return their content without the success envelope; their failures still use the failure shape. A
    success is therefore told by the absence of the failure shape, not by `"success": true`.
    - the Semantic Layer detail read returns the schema bundles as they are (SL-C6).
    - the Skill load returns its header line and the registered body verbatim (ACC-I5d); a repeated load whose body is
      still in the conversation returns one plain line saying so.
- **See**: MSF-C10 (the structured result and its schema) · MSF-C12
- **Why**: one shape lets the model read every tool's success and failure the same way. The two exceptions: the query
  agent reads the same schema JSON in its prompt, so wrapping only the tool result would show one content in two
  shapes; and JSON escaping makes a skill procedure hard to read, while the header line is what evidences a load in the
  conversation, so changing it loses that evidence in conversations already stored.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetTableSchemaHandler` · `SkillHandler` · `ToolResponse`
- **Tests**: `ToolResponseTest`
<!-- /generated -->

#### MSF-C14 · A no-op edit is a corrective rejection that echoes the current state
- **When**: an edit op of the operator tools
- **If all**:
  - it makes no real change (`expr` compared in normal form, `name` byte-exact)
- **Then**: reject with `NO_OP_EDIT` (`success` false) without any service write, and echo the stored `name` and `expr`
- **Otherwise**: write the edit
- **See**: MSF-C13 (the failure shape)
- **Why**: an incident — the model looped resubmitting a description identical to the stored one, with two enablers:
  (a) a no-op returned success true, so there was no "no progress" signal; (b) the response echoed only SQL, not the
  current description, so the model could not see that its submission equaled the stored value. Closing both stops
  endless identical resubmission, and when the wording to add or remove is absent from the current value, the model
  sees it is editing a different entity.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnEditHandler#handle` · `ExpressionEditHandler#handle` · `JoinEditHandler#handle` · `SetColumnVisibilityHandler#handle` · `TableEditHandler`
- **Tests**: `ColumnEditHandlerTest` · `EditColumnLabelHandlerTest` · `EditContextHandlerTest` · `EditDocumentHandlerTest` · `ExpressionEditHandlerTest` · `JoinEditHandlerTest` · `SetColumnVisibilityHandlerTest` · `TableEditHandlerTest`
<!-- /generated -->

#### MSF-C15 · Edit and delete ops name their target and carry no proof of reading
- **Applies to**: edit and delete ops on semantic column, expression, join and context
- **Rule**: the target is set by name (and qualifiers such as type, owner, description). The call carries no token showing
  the item was read, and the server keeps no record of reads. When several people on one account edit the same item at
  once, the later write wins silently; the remedy is separate accounts and Branches.
- **See**: MSF-I4 (the session keeps no record of what the agent read)
- **Why**: the name resolver stops wrong targets, and conflicts between people show in the diff and PR approval when each
  Branch merges. A write-time token makes the agent copy a value it cannot verify, and forces a re-read every time context
  is cleared even when the name is known (ADR r5wqbn).

<!-- generated: spec-links — do not edit -->
- **Code**: `CustomContextLookup` · `EditContextHandler` · `PromptLookup`
- **Tests**: none
<!-- /generated -->

#### MSF-C16 · A confirmation card has one response shape
- **Applies to**: the result of an operator tool op that raises a confirmation card (whether an op needs one is UX-I20's, and asking the person through the client is MSF-C8's)
- **Evaluation**: first matching row, top to bottom

| # | Condition | raise |
|---|---|---|
| 1 | the op is a write `ExecuteSql` sends to a DB Source with writes on | the write breakdown (QB-C12) where the other rows carry `impact`; the card is outside the Version, on no Branch, and declining takes a free-text reason |
| 2 | a bulk force-approve, reject or deactivate of Column Label store rows | `changes`, no `impact`: each row that changes (its column and wording, its state now and the state applying gives it); and `leftOut`: each chosen row or id it does not change, with the row's state or that it is not of this Universe; the card carries only the rows that change, so a row left out of the preview is not written even if its state changes before the press |
| 3 | a Column Label store write that is not that bulk | `impact` holding only `columnLabels` — the column's ACTIVE labels, which taking down rejects and a new label goes ahead of — with the new label next to `targets` as `newLabel` |
| 4 | replacing a semantic table's Access Rules, or setting a semantic column's Masking or its Encryption / Decryption Key Name | `changes`, no `impact`: each changed rule or field with its current and new value, and `previews` of what the new values do, computed without saving or running anything — the Masking Format on the column's samples, and the Gold SQL that reads the table shaped by the new rules or wrapped with the new key names |
| 5 | a column exclusion | `impact` and `accessRules` — the Access Rules using those columns, which stay as written and are refused as a defect (or skipped when best_effort) until fixed (SL-I48) |
| 6 | a delete | `impact` and `affectedTests` (SL-C18) |
| 7 | otherwise | `impact` |

- **Also**:
  - every card, whatever the row, returns `applied` false, `confirmRequired` true, `targets` and `card` — the op and the
    call's own arguments, which applying runs. The shape is one for every op, so the agent reads every preview alike.
  - `impact` groups what the op would do: `deleted` (expressions and joins that go with it), `rewritten` (expressions,
    joins and descriptions a rename rewrites) and `kept` (descriptions and Universe-owned custom context bodies that cite
    the target and stay as written, SL-I42), each listing `expressions`, `joins` and `descriptions`. A group with nothing
    in it is omitted, and the message names only the groups that remain.
  - the result is the agent's to read: stored names and values, and English. The person reads the card of UX-I28, made from
    the same change; the result carries that card's words beside the stored values (`changes[].shown`, `lead`, `says`).
- **See**: UX-I20 · MSF-C8 · SL-I40 (rename) · SL-I43 (expression delete) · CL-I13 (Column Label)
- **Why**: one shape lets the agent read every preview alike, and a message that names an empty group tells the operator
  that something goes which does not. The card carries the call's own arguments so that what the person applies is
  exactly what they saw.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentState#approvesWrite` · `AgentState#confirms` · `ColumnEditHandler` · `ConfirmCardApplyService` · `ConfirmCardApplyService#decline` · `EditColumnLabelHandler` · `ExecuteSqlHandler` · `ExpressionDeleteHandler` · `SetColumnVisibilityHandler` · `TableEditHandler` · `WriteAskData`
- **Tests**: `AccessRulesWaitForAPressTest` · `AgentWriteServiceTest` · `ColumnDeleteHandlerTest` · `ColumnEditHandlerTest` · `ColumnMaskingWaitsForAPressTest` · `ConfirmCardApplyServiceTest` · `DecisionTrainingToolsKeepEachStepsGateTest` · `DecodingRuleColumnProfileTest` · `DetectionReviewTest` · `DocumentQueryCardHandlerTest` · `EditColumnLabelHandlerTest` · `EditUniversesHandlerTest` · `ExecuteSqlAsksBeforeAWriteTest` · `ExpressionDeleteHandlerTest` · `ImportTablesHandlerTest` · `JoinDeleteHandlerTest` · `PickTrainingExampleAnswersHandlerTest` · `QueryGuardButtonsTest` · `SetColumnVisibilityHandlerTest` · `SettingAreaResourcesVersionTest` · `SubmitAnalysisReviewHandlerTest` · `TableDeleteHandlerTest`
<!-- /generated -->

## 6. Intended asymmetries / exceptions

#### MSF-A1 · Auto-branch is a convenience, not a safety device
- **Applies to**: management writes when MSF-I2's auto-fork does not happen
- **Rule**: MSF-I1 still holds. The worst case without auto-branch is "the operator must name a Branch by hand", never "main
  is polluted". The seam (version write guard) owns safety; the entry point owns convenience.
- **Why**: safety that depends on a channel's convenience code would vanish with it.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchWriteTools` · `SemanticLayerService` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `VersionWriteGuardStatusTableTest`
<!-- /generated -->

#### MSF-A2 · A tool that goes out returns everything; no knob scopes its response
- **Applies to**: data leaving the perimeter through management tools
- **Rule**: everything a management tool returns has left the air gap once the outside frontier model sees it:
  `GetWorkflowTrace` returns everything the internal agent saw (prompt, messages, results; the largest leak surface, which
  can include customer data), and `GetLog` returns log *contents*. **The egress is accepted; that exposure is the value.**
  There is **no scoped-response knob**: a tool that goes out returns everything it returns in the console. A deployment
  that cannot accept the egress turns the whole server off with `quvi.mcp-server.enabled=false` (MSF-T5), or keeps a
  whole tool off the surface with Tool Policy (MSF-ID13).
- **Why**: seeing logs and traces (context-heavy debugging) is the feature's reason to exist; "MCP on, but `GetLog` and
  `GetWorkflowTrace` off" is a shell without its core, so the product keeps no such list; a deployment that still wants a
  tool off decides that itself (MSF-C2). A scoped knob is over-engineering;
  scoped redaction waits until a real need arrives.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServer#PROPERTY_ENABLED` · `McpServerToolService#listTools` · `ToolPolicyService`
- **Tests**: `McpServerBoundaryTest`
<!-- /generated -->

#### MSF-A3 · Surfaces differ in how far a write can be undone
- **Applies to**: writes of the operator tools
- **Rule**: how far a write can be undone is decided per write, not per surface.
  - A write to the Semantic Layer or a Version's values never lands on main (MSF-I1) and goes through a non-main
    Branch, so an outside agent's mistake can be undone until merge.
  - A write outside the Version axis has no Branch and takes effect at once. **The agent never makes one alone**: its
    call writes nothing and returns what will change, and the write happens only when the person confirms it through
    the client (MSF-C8); a client that cannot ask writes nothing. Which writes these are is the console's own list of
    what a person confirms (MSF-C16), not narrowed here (MSF-C2).
  - Once confirmed, such a write is undone only by a person writing it back, and some are not undone at all:
    dissolving a Universe deletes what accumulated in it (UNI-I1).
  - A deployment that wants one of these writes off this surface hides it with Tool Policy (MSF-ID13).
- **Why**: reversibility, not complexity, decides how much a surface may open; check this axis first when adding a surface
  (ADR 0077). Where no merge stands between a write and the deployment, the person's confirmation is that guard, so a
  surface that cannot ask for it writes nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConfirmCardApplyService#writesVersion` · `EditColumnLabelHandler` · `McpPersonDecision` · `McpServerToolService`
- **Tests**: `CustomContextWritesLandOnABranchTest` · `EditColumnLabelHandlerTest` · `McpPersonDecisionTest` · `McpServerSurfaceBoundaryTest`
<!-- /generated -->

#### MSF-A4 · GetLog is an egress concern, not an RCE surface
- **Applies to**: `GetLog`
- **Rule**: the log command interpreter interprets bash-like commands (tail, grep, sed, sort, uniq, cut, …) **inside the JVM** and never starts a
  host shell, process or file. Sources come from the configured allowlist (`quvi.log-sources`); one read's output is a share of the
  reading model's window, not a fixed size (SBX-C4).
- **Why**: execution is sandboxed, so what remains is exposure of log contents only (MSF-A2).

<!-- generated: spec-links — do not edit -->
- **Code**: `LogCommandInterpreter` · `LogSourceService#read`
- **Tests**: `LogCommandInterpreterTest`
<!-- /generated -->

#### MSF-A5 · Console and MCP used together tune different Branches; nothing converges them
- **Applies to**: one operator driving the console and MCP at once
- **Rule**: MCP sees only its own channel pointer (MSF-I2), so it neither inherits nor follows the console's Branch, and the
  console neither reads nor writes MCP's pointer: no connection pulls, or is pulled to, another's active Branch (MSF-I4). To
  align them a person switches explicitly with `/mcp__quvi-data__branch <name>` (MSF-C5). Both channels writing the same
  Branch at once is allowed.
- **Why**: automatic convergence means "MCP's target moves without MCP knowing"; automatic inheritance means "MCP writes
  silently on someone else's active Branch". Inheriting the console pointer once at `initialize` landed nondeterministically,
  since that pointer is the most recently updated slot nobody designated (ADR 0051 §2).

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#rememberMcpBranch` · `BranchContextService#resolveMcpBranch` · `McpServerController#pinInitialBranch` · `McpServerToolService#resolveVersionId`
- **Tests**: `McpSessionBranchPinTest`
<!-- /generated -->

#### MSF-A6 · A stale pin fails without fallback, the opposite of the console
- **Applies to**: a stale pin and a gone pin
- **Rule**: the console clears a closed persistent Branch pointer and silently falls back to main. MCP never moves a pin
  silently: a stale pin fails the call (MSF-I2 row 3), and a gone pin moves to main only with a notice in the result
  (MSF-I2 row 3a). That move happens on the first `tools/call` or `branch` prompt, not at `initialize`, which pins the
  pointer as it reads it. A pointed Branch frozen by an open Pull Request is neither: it stays pinned (SV-C20).
- **Why**: the console shows its Branch persistently, so its fallback is visible; MCP does not, so an invisible fallback is a wrong-target
  edit. A gone pin can move because the move is announced in the result the agent reads, and its next write forks from
  main instead of landing anywhere the person did not pick; a stale pin cannot, because moving it would carry the work of
  one Universe into another.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerToolService#callTool` · `McpServerToolService#resolveVersionId`
- **Tests**: `McpSessionBranchPinTest`
<!-- /generated -->

## 7. Transport / SDK

#### MSF-T1 · Transport is plain JSON-RPC 2.0 over HTTP POST request and response
- **Applies to**: every surface
- **Rule**: every tool answers with a single JSON response, so no streaming lifecycle is needed. Asking a person
  mid-call is two such responses, not a stream (MSF-C8). The way not to hold a long
  job in one call is not a different transport but **splitting submit from receive**. `GetWorkflowTrace` and `GetLog` progress streaming never existed (both are
  snapshot request/response), so leaving it out is simplification, not regression. Live follow (real only for `GetLog`)
  gets SSE when real demand arrives. The server-to-client direction (GET SSE) is MSF-I11: an empty channel, off by default.
- **Why**: one layer of raw JSON-RPC over POST keeps the control-plane transport clean.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController#handle` · `McpServerToolService#callTool` · `McpToolSupport#toolResult`
- **Tests**: `McpServerBoundaryTest`
<!-- /generated -->

#### MSF-T2 · No MCP server SDK; raw JSON-RPC implemented directly
- **Applies to**: the server implementation
- **Rule**: quvi-data's MCP *client* is already plain JSON-RPC with no SDK (`initialize` with `Mcp-Session-Id` cache, `tools/list`
  with cursor pagination, `tools/call`) behind a client interface; the server is the same pattern reversed (thin JSON-RPC
  handler plus catalog dispatch).
- **Why**: an SDK (Spring AI and the like) gives transport and JSON-RPC plumbing for free, but the real difficulties here
  (token identity, acting identity, session to Branch; MSF-I2, MSF-I4, MSF-OD2) are quvi-data's own, and forcing them into an SDK's
  worldview only costs. It also fits the air-gap's conservative dependency policy.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServer` · `McpServerController`
- **Tests**: none
<!-- /generated -->

#### MSF-T3 · Error and session semantics
- **Applies to**: every MCP request
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | `initialize` carries no valid access token | 401 |
| 2 | `Mcp-Session-Id` is unknown or expired | 404, distinct from 401 (MCP convention: the client re-initializes) |
| 3 | mid-session, the call carries no valid access token (expired, revoked, or the person is gone) | 401 with the `WWW-Authenticate` challenge, so the client gets a token again; the session is kept |
| 4 | `MCP-Protocol-Version` names a version the server does not speak | 400 with `-32022` and the supported versions (MSF-T7) |
| 5 | `tools/call` names a tool the surface does not have | JSON-RPC `-32602`, HTTP 200 (MCP's protocol error for an unknown tool) |
| 6 | otherwise | no; a failing tool *execution* is not a JSON-RPC error, it is `result.isError` (fail the call; MCP convention, symmetric with quvi-data's MCP client) |

- **Also**: the controller, not a filter, issues 401 and 404. The MCP paths are fully open in the security configuration and
  the MCP server controller guards itself.
- **Why**: a filter stage (authentication required plus entry point) can only answer 401, so it could never give a stale
  session its 404. Row 5 is MCP's split: an unknown tool is a malformed request, not a run that failed. A tool the
  surface has but this person may not call is not row 5 — that refusal is the call failing (row 6), with the reason.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#callTool` · `McpServerController#sessionScoped` · `McpServerController#touchSession` · `McpServerController#unknownTool` · `McpServerToolService#offers` · `McpStatelessProtocol#unsupportedVersion` · `McpToolCalls#contained`
- **Tests**: `McpServerBoundaryTest` · `McpServerDataPlaneBoundaryTest` · `McpServerStatelessBoundaryTest` · `McpToolCallsTest`
<!-- /generated -->

#### MSF-T4 · Protocol surface values mirror quvi-data's MCP client
- **Applies to**: what `initialize` advertises and which methods are handled; a lookup, not a decision
- **Rule**:
  - `initialize` answers the version the client asked for when it is a session version, otherwise `2025-06-18`, the value
    quvi-data's MCP client uses. The stateless revision (`2026-07-28`) is served beside it (MSF-T7); quvi-data's own client does not
    speak it, so on that revision server and client differ.
  - `capabilities`: `tools` and `prompts` always (the `branch` prompt only on the Branch-versioned surface and to a curation reader, MSF-I9, MSF-OD4; Starter Questions, MSF-DC5), and `resources` with
    the Skills extension (`extensions["io.modelcontextprotocol/skills"]`) on every surface, since skills go out as
    resources (MSF-IC1); no logging or sampling on the door (DATA: MSF-DC1).
  - `serverInfo: { name: <surface name>, version: <quvi-data version> }`; the name is `quvi-data` (§2 Surfaces).
  - Response `Content-Type` is `application/json`. Clients send `Accept: application/json, text/event-stream`; the server
    answers JSON only.
  - Methods: `initialize`; `notifications/initialized` (best-effort no-op, 202 with empty body allowed); `tools/list` (cursor
    pagination contract; today every surface answers one page and omits `nextCursor`); `tools/call`; `prompts/list` and
    `prompts/get`; `ping`. `Mcp-Session-Id` is issued as a response header (MSF-C1). The stateless revision's methods and wire: MSF-T7.
- **Why**: client and server must agree on the wire; quvi-data's own client already settled these values.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServer#PROTOCOL_VERSION` · `McpServer#SESSION_PROTOCOL_VERSIONS` · `McpServer#STATELESS_PROTOCOL_VERSIONS` · `McpServer#negotiateSessionVersion` · `McpServerController#initialize`
- **Tests**: `McpServerBoundaryTest` · `McpServerStatelessBoundaryTest` · `McpServerSurfaceBoundaryTest`
<!-- /generated -->

#### MSF-T5 · Server enablement is a serving switch, not a toggle decision
- **Applies to**: whether the forward server is mounted at all
- **Rule**: the server component is gated by `quvi.mcp-server.enabled=true`, **off by default**, and switched on per deployment
  by env var (`QUVI_MCP_SERVER_ENABLED=true`), like `quvi.query-guard.enabled`. It is a forward *server* gate, distinct from the
  client settings `quvi.mcp.*`, and a separate layer from what is exposed (MSF-A2).
- **Why**: a deployment must be able to keep the whole door shut.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServer#PROPERTY_ENABLED` · `McpServerController` · `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### MSF-T6 · The seam is locked by boundary tests
- **Applies to**: the forward JSON-RPC contract
- **Rule**: each point below is locked by a `boundary` test at the seam, as a client meets it: `initialize` refusal
  without a token and pass with one, the `tools/list` catalog, `tools/call` dispatch with main-write refusal, 404 on a
  stale session. The surface axis separately: the `/mcp` alias and the canonical path share a session, another surface's
  session id is 404, per-surface capability advertising, and allowlist refusal.
- **See**: MSF-I1 · MSF-I10 · MSF-C1 · MSF-C2 · MSF-T3
- **Why**: the goal is measuring the contract, not the internals behind it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController`
- **Tests**: `McpServerBoundaryTest` · `McpServerSurfaceBoundaryTest`
<!-- /generated -->

#### MSF-T7 · One endpoint serves both revisions; each request says which
- **Applies to**: every POST and GET on every surface
- **Evaluation**: first matching row, top to bottom

| # | Condition | serve statelessly |
|---|---|---|
| 1 | the method is `initialize` | no |
| 2 | the version in `params._meta`, or without it the `MCP-Protocol-Version` header, is a stateless version | yes |
| 3 | `params._meta` carries a version that is not a session version | yes, refused below as unsupported |
| 4 | otherwise | no: the session revision (MSF-T3, MSF-T4) |

- **Also**:
  - A stateless request is checked before identity, each failure a 400 carrying an error that revision defines, so a
    client that speaks both revisions corrects and retries instead of falling back to `initialize`: `_meta` lacks the
    version or `clientCapabilities`, `-32602`; `MCP-Protocol-Version`, `Mcp-Method`, or for `tools/call`, `prompts/get`
    and `resources/read` `Mcp-Name` (a base64-wrapped value decoded first) is missing or differs from the body, `-32020`;
    a version the server does not speak, `-32022` with `supported` (every version, newest first) and `requested`.
  - Then identity (MSF-I13): 401 as in MSF-T3 and MSF-DC1.
  - `server/discover` returns `supportedVersions`, the `capabilities` that `initialize` advertises on that surface, and
    `instructions`. On DATA both name in `_meta` the resource the Decoding Rules are read from, on every deployment and to every
    client (DR-C3). `tools/*`, `prompts/*` and the Skills methods behave as on the session revision. On DATA, where MCP
    Event is turned on, `server/discover` also lists the MCP Events extension and `events/*` are served (`mcp_event.md`
    MEV-T1). A method the revision lacks (`ping`, `subscriptions/listen` — the Events extension needs it only for
    list-change notices, which this server does not send) is 404 with `-32601`. A notification is 202 and ignored.
  - Every result carries the server's name and version in `_meta`, and every complete result carries
    `resultType: "complete"`; a result that asks the person keeps its `input_required` (MSF-C8). The list results
    (`server/discover`, `tools/list`, `prompts/list`, `resources/list`, `resources/templates/list`, `resources/read`)
    carry `ttlMs` 60000 and `cacheScope: "private"`: lists are filtered per person (MSF-ID8) and `instructions` carry the
    person's account line (MSF-IC4), so a shared intermediary must not serve one person's list to another (MF-I6). With no change
    notification, the TTL bounds how long a Tool Policy or Semantic Context edit takes to reach a client.
  - No `Mcp-Session-Id` is issued, and a GET is 405 (MSF-I11).
  - The proxy (MSF-I7) passes `Mcp-Method` and `Mcp-Name` with the other protocol headers; without them every stateless
    request through it is a 400.
- **Why**: deployed clients (operators' configured agents, mcp-fuse) speak the session revision and the
  server cannot move them (the reason the `/mcp` alias stays, MSF-I10), while new clients speak only the stateless one.
  Serving both on one endpoint, chosen by how each request opens, is what the revision defines for a server in that
  position and needs no deployment setting. Checking the wire before identity lets a client probe which revisions the
  server speaks without credentials.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController#discover` · `McpStatelessProtocol#complete` · `McpStatelessProtocol#isStateless` · `McpStatelessProtocol#validate`
- **Tests**: `McpServerStatelessBoundaryTest`
<!-- /generated -->

## 8. Data plane — DATA surface (`/mcp/data`)

**The door through which an outside orchestrator gets data.** With the query agent's tools, the outside agent reads schema and
writes SQL itself; quvi-data runs no model on this surface. Decided in ADR m8qx2c, which replaces the
delegated auth of ADR 0158 and sy6j5m. The identity contracts (MSF-ID1, MSF-ID3) apply equally to the Data Endpoint tools on
this surface (§8a).

### 8.1 Invariants

#### MSF-ID1 · Identity is an OAuth access token a person consented to give the client
- **Applies to**: every call on the user surface
- **Rule**: the identity is the access token of §8b, or an access token from an external issuer the customer trusts
  (MSF-IA10). Delegated headers (api key plus `X-Quvi-User-Id`) set no identity here: the API key auth strategy steps aside on
  all MCP paths (MSF-I8). `initialize` pins the token's person, and every later call carries the token again. A call whose
  token's person differs from the pinned person is refused with 401: one MCP session belongs to one person.
- **Why**: a path where whoever holds the key can insert any id is a path to reading data in a person's name without that
  person's consent. A door opened outward needs the person's consent as its identity.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy#authenticate` · `McpServerController#handle` · `SessionAuthenticationStrategy#authenticate`
- **Tests**: `McpOAuthExternalTokenAuthenticationTest` · `McpServerDataPlaneBoundaryTest`
<!-- /generated -->

#### MSF-ID2 · Tool arguments carry no identity
- **Applies to**: the input schemas of every tool this surface defines
- **Rule**: zero properties resembling sender, userId or email, locked by a property test. Identity comes from the transport
  (the token), never from arguments; once in a tool signature it becomes an external contract (MSF-I6) and is hard to take back.
- **Why**: the model inside the caller builds the arguments. An identity argument would be model output, and a user merely
  saying *"check my manager's too"* gives the model a reason to change it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointCatalog`
- **Tests**: `McpDataPlaneSchemaPropertyTest`
<!-- /generated -->

#### MSF-ID3 · Only registered users get in
- **Applies to**: every call on the user surface
- **Rule**: only a logged-in registered user can consent, so a token's owner is always a registered user. The virtual customer
  (default Universe) and anonymous users never enter through MCP. A call from a person deleted after the token was issued is
  refused with 401.
- **Why**: everything downstream (permissions, Universe, masking) needs a real person to read from.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy#authenticate` · `UserRoleService#authenticationOf`
- **Tests**: `McpOAuthExternalTokenAuthenticationTest` · `McpServerDataPlaneBoundaryTest`
<!-- /generated -->

#### MSF-ID4 · Permissions, Universe and masking are all the person's own
- **Applies to**: every result on the user surface
- **Rule**: the floor is everyone signed in. Rows are masked for the viewer's role, the same judgment as the
  other exits to people, never different on this surface (DM-O1, DM-O2, ADR 0157). **Only masked values go out; no path
  exports originals.** The permission attributes access rules read are the ones the token carries (MSF-IA4).
- **Why**: one person, one judgment, whichever door the data comes through.

<!-- generated: spec-links — do not edit -->
- **Code**: `AskDataStore#readResponse` · `McpServerController#dataPlane` · `Nl2sqlResponse#forDisplay`
- **Tests**: `McpServerDataPlaneBoundaryTest`
<!-- /generated -->

#### MSF-ID8 · The product decides what is offered; MCP Gateway decides to whom
- **When**: `tools/list` on DATA
- **If all**:
  - Tool Policy (AR-I13) lets this person call the tool; a surface policy (`quvi-data:<tool>`) takes precedence over the tool
    policy
- **Then**: expose the tool
- **Otherwise**: do not expose it; it is left out of `tools/list`
- **Also**: the product's candidates are the tools of MSF-DC2: the query agent's tools that mean something outside.
  `AskUserQuestion`, `Skill` and `Suggest*` are left out. An operator may hide a candidate (MSF-ID13).
- **Why**: showing a tool and blocking it on call lets the agent learn only after it has planned around it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointToolService#listTools` · `McpDataPlaneService#listTools` · `ToolPolicyService#forSurface`
- **Tests**: `McpConnectionToolNamesTest` · `McpGatewaySurfaceRowShowsTheGatingPolicyTest` · `McpStarterQuestionToolTest` · `ToolPolicyGateTest`
<!-- /generated -->

#### MSF-ID9 · The direct-write tools are the query agent's own
- **Applies to**: the query agent's tools on DATA
- **Rule**: their definitions (name, description, schema) are the ones linked to the SQL_AGENT step, unchanged. Lookup
  follows the query consumer's policy, treating tables and columns closed to the person as absent (`GetTableSchema`,
  `ListTables`), against main of the person's Universe, or the Branch a Branch-reading connection names (MSF-ID16).
  `ExecuteSql` passes the same gates as the DB browser editor (Access
  Shaping, read-only judgment, DB Source resolution) and returns rows masked for the role; a write is asked, not refused,
  where its DB Source has writes on (SX-C6, MSF-C8). It executes as the query
  agent's does — document functions, keep (`load`), assembly, analysis functions, the Query Guard gate (YJ-Q029) — with
  this MCP session as its Query Scope (FED-C7), and splits a Federation SQL into its pieces as a saved statement is
  split (FED-I13.1). Continuation read numbers (`resultIndex`) belong to this MCP session. A
  request of the session-less revision has no Query Scope: `load` and analysis functions are refused there.
- **Why**: access rules, masking and the read-only judgment are post-processing outside the agent loop, so they apply whoever
  writes the SQL. The boundary is the gates a statement passes, not whether the outside agent writes it.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSqlService#read` · `ComponentFactory#buildDataToolSurface` · `ExecuteSqlHandler` · `McpDataPlaneService#direct` · `McpSession#dataState`
- **Tests**: none
<!-- /generated -->

#### MSF-ID11 · A large result says so: `largeResult: true` when its total row count reaches the deployment's threshold
- **When**: a `CreateDataEndpoint`, `CallDataEndpoint` or `ReadDataEndpoint` result is returned
- **If all**:
  - the threshold `quvi.mcp-server.large-result-rows` (default 250,000 rows) is not 0
  - the result's total row count is at or above it
- **Then**: mark the result `largeResult: true`; the tool description says what it means: the result streams to storage with
  only a sample inline, and rerunning that SQL through a Data Endpoint on every call takes minutes
- **Otherwise**: the field is absent (never `false`)
- **Also**: nothing is asked or blocked; results are never cut or refused (NR-I5, CR-I24). The threshold is per deployment and
  is one number of rows, although wider tables are slower at the same count. The default came from preview measurements:
  execution plus row storage costs about 0.1 ms per row on a 5-column table (2 million rows in about 3 minutes) and about
  0.5 ms per row on a 101-column table, so 250,000 rows take about 24 s and about 2 minutes.
- **Why**: this surface's reader is an outside orchestrator (Claude, Codex and the like), which no on-screen notice reaches. Given
  only a row count, the agent cannot know whether that count is "slow" in this deployment; the server measured the line, so the
  server must say it. A chat notice on the same threshold lost its audience once the report entry went (ADR h6m2zx) and an agent
  became the only way to build a report (ADR [x9d2mk](../adr/x9d2mk-large-results-are-told-to-the-agent-not-shown-on-the-screen.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#markLarge` · `McpServer#isLargeResult`
- **Tests**: `McpDataEndpointServiceTest`
<!-- /generated -->

#### MSF-ID13 · An operator can hide a surface's tool, and hiding is a different axis from who may call it
- **Applies to**: each candidate tool of the data surface (MSF-ID8) and each tool of the operator tools' half (MSF-C2)
- **Evaluation**: first matching row, top to bottom

| # | Condition | expose | fail the call |
|---|---|---|---|
| 1 | the operator hid it | no | yes, for everyone, a person its Tool Policy names included |
| 2 | otherwise | as Tool Policy decides (MSF-ID8) | as Tool Policy decides |

- **Also**:
  - Only a tool a surface offers can be hidden there. A tool the data surface never offers (`Suggest*`,
    `AskUserQuestion`, `Skill`) has nothing to hide on it. A tool of an external MCP Server is on the operator tools'
    half only, when wired to the agent (MSF-C2).
  - Hiding binds this surface only: the tool's own definition in the context is untouched.
  - Hiding binds every client of the surface alike.
  - The conditions the tool's surface policy held stay while it is hidden and apply again when it is shown.
  - Nothing is hidden by default, so a deployment that hid nothing offers the candidates it always did. Hiding is kept in
    Resources Version with the Tool Policy.
  - MCP Gateway lists every tool the operator tools' half can offer, wired or not, so a tool can be hidden before it is
    wired. A row of that surface that no Universe's main node of the operator tools carries (linked, standing with a linked tool, or a
    product default that a main with no such node yet is seeded with; CTX-I12) is marked as offered to no one; it can
    still be hidden.
- **Why**: the product fixes what the surface may offer; an operator's deployment may still not want a candidate out there
  (`ExecuteSql`, say). Tool Policy answers to whom, and its "anyone" cannot say "no one", so hiding was
  only reachable by naming a role nobody holds. Keeping the old conditions lets a hide be undone without rebuilding them.
  Hiding decides what the deployment offers, not to whom, so it does not split one client from another.
  A row the screen shows as offered while no node carries it hid that a deployment lacked the tool: a seed default
  reaches only nodes made after it shipped, and the operator tools' half is meant to offer every operator tool (UX-I4).

<!-- generated: spec-links — do not edit -->
- **Code**: `MainWiring#carriedOnAnyMain` · `McpDataEndpointToolService#requireCallOpen` · `McpDataPlaneService#listTools` · `McpGatewayService#put` · `McpGatewayService#withTools` · `ToolPolicyService#check` · `ToolPolicyService#forSurface` · `ToolPolicyService#forSurfaceCallers`
- **Tests**: `MainWiringTest` · `McpGatewayUnwiredRowReachesTheAgentTest` · `McpServerStatelessBoundaryTest` · `McpSurfaceHiddenToolTest`
<!-- /generated -->

#### MSF-ID14 · A question an outside client asked over MCP is a person's question
- **Applies to**: a turn recorded with the MCP kind
- **Rule**:
  - an MCP turn is a person's question: it is counted with the user questions (SLR-C38), and Anomaly Watch
    reads it as it reads a person's question.
  - a parent turn the caller sent does not change that: any caller can send one.
  - a sub-run under a parent turn that is not an MCP turn is not a person's question.
- **Why**: outside agents come through the same door as every client, so without a kind of its own an outside agent's
  question would stand in Trace and Statistics as a chat question and could not be found or counted apart.

<!-- generated: spec-links — do not edit -->
- **Code**: `WorkflowType#isUserQuestion`
- **Tests**: `McpTurnWithAParentIsStillAQuestionTest`
<!-- /generated -->

#### MSF-ID15 · A data connection may name a Branch to read on its URL
- **When**: a request on `/mcp/data` or `/mcp` whose URL carries `branch` (`?branch=<Branch name>`)
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | pin |
|---|---|---|---|
| 1 | the URL names main | no | nothing: the connection reads main, as without `branch` |
| 2 | the person stands in no Universe, **or** holds none of the curation readers' roles (the roles that may run Eval Cases, and Auditor), **or** their Universe has no open (ACTIVE or PR_OPEN) Branch of that name | yes, 400 with the reason, and no session is issued | — |
| 3 | otherwise | no | that Branch: the connection is a Branch-reading connection on DATA (MSF-ID16) |

- **Also**:
  - The session revision judges rows 2 and 3 at `initialize` and keeps the
    Branch for the session; a later request of that session whose URL names another Branch, spells the name otherwise,
    or names none, is another connection's, so the session is unknown there (404, as on another surface's path,
    MSF-I10).
  - A name is matched ignoring case, and an open Branch written exactly as the name wins. When no Branch is written
    exactly so and several match ignoring case, the request is refused as row 2, naming them as written. The stateless revision
    judges every request (MSF-I13).
  - A Branch that stops being open while a session reads it (merged, closed, deleted), **or** a person who stops
    holding a curation reader's role, fails every later call of that session: `tools/call` fails the call and any other
    method fails with a JSON-RPC error. The connection never reads main in its place.
  - The proxy (MSF-I7) passes the URL's query as it came.
- **Why**: an Eval Run on a Branch (`eval_infrastructure.md` TI-C20) measures an agent that answers through the data
  surface the usual way, so that surface must read the Branch. The URL carries it because every request of both
  revisions carries the URL, and the client fixes it in configuration where the model answering cannot change it. A
  Branch is unmerged curation work, so only those who read curation records read it. Ignoring a `branch` where it is
  not read would let a run believed to measure a Branch measure main without a sign.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpBranchRead#resolve` · `McpBranchRead#sameConnection` · `McpBranchRead#unreadableReason` · `McpServerController#doorOf` · `McpServerController#readBranchOf`
- **Tests**: `ABranchIsNamedExactlyOrRefusedTest` · `ADataConnectionReadsTheBranchOnItsUrlTest`
<!-- /generated -->

#### MSF-ID16 · A Branch-reading connection reads that Branch's Version and writes nothing
- **Applies to**: every request on a Branch-reading connection (MSF-ID15)
- **Rule**:
  - It offers `ListTables`, `GetTableSchema`, `RetrieveCodeMapping`, `ExecuteSql` and `MakeDataResponse`, each as on
    DATA (MSF-ID9, MSF-DC2) but against the Branch's Version: its Semantic Layer names, Expressions, Joins, Code Mapping
    and Access Rules.
  - No other tool is offered: the Data Endpoint tools and endpoints kept as tools, `SendNotification`,
    `RegisterVoc`, `ListStarterQuestions`, the Audit Log tools, the screen, Prospector and Document indexing tools are
    left out of `tools/list`, and a call to one fails the call with the reason and leaves an Audit Log line. A tool
    added to DATA later stays off this connection until this card names it.
  - `ExecuteSql` refuses a statement that is not read-only without asking anyone, even as a person's approved answer
    (`sql_execution.md` SX-C6 row 5).
  - On the stateless revision its `cursor` (MSF-I13) carries the Branch, and reads on only on a connection that reads
    the same Branch; anywhere else it is refused in the tool result with a sentence naming both. A cursor that carries
    no Branch reads on only on a connection that reads main.
  - `instructions` name only the tools offered, and after the account line (MSF-IC4) one line names the Branch and its
    versionId and says the connection writes nothing. The Semantic Context served is the Branch's Version's (MSF-IC1). A result carries no per-call Branch notice, unlike MSF-OD4.
- **Why**: the connection exists so an answering agent sees a Branch's definitions as it would see main's. What a data
  answer leaves behind — a Data Endpoint, a notification, a VOC, a written row, a conversation (Session) — stands on main
  and outlives the Branch, which can be dropped; built from unmerged definitions it would stand on definitions main never
  got. A tool that does not read the Version has nothing to do with what the connection is for. The connection chose
  its Branch, so a notice on every result would only make the measured agent's context differ from a main connection's.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExecuteSqlHandler#write` · `McpCustomContext#instructionsOf` · `McpDataPlaneService#branchOf` · `McpDataPlaneService#readsTheBranch` · `McpDataToolRouter#dispatch` · `McpDataToolRouter#listTools` · `McpServer#INSTRUCTIONS_DATA_ON_A_BRANCH` · `McpStatelessHandles#readElsewhere`
- **Tests**: `ABranchConnectionReadsThatBranchTest` · `ACursorReadsOnOnlyOnTheVersionItCameFromTest` · `ADataConnectionReadsTheBranchOnItsUrlTest`
<!-- /generated -->

### 8.2 Contracts

#### MSF-DC1 · initialize on DATA
- **When**: `initialize` on `/mcp/data`
- **If any**:
  - `Authorization: Bearer <access token>` is missing
  - the token fails verification (§8b)
- **Then**: refuse with 401 and `WWW-Authenticate: Bearer resource_metadata="<protected resource metadata URL>"`, from which
  the client finds the authorization server and gets the person's consent
- **Otherwise**: issue `Mcp-Session-Id` and pin the token's person. `capabilities` are `tools`, `prompts` (MSF-DC5),
  `resources` and the Skills extension (`extensions["io.modelcontextprotocol/skills"]`, §8d); `serverInfo.name` is
  `quvi-data`; `instructions` is the surface guide followed by the Semantic Context memory (§8d). The guide carries what any
  agent needs to use the tools as QUVI's own agent does: write numbers with
  `MakeDataResponse`, never total or average a partial result's visible rows, take a chart's rows from a Data Endpoint,
  and when to offer a VOC — a VOC exists only once the person sends it.
- **Why**: the 401 is how a standard client discovers where to ask for consent.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#instructionsOf` · `McpOAuthServer#challengeOf` · `McpServerController#initialize` · `McpSurface`
- **Tests**: `McpDataSurfaceGenericClientTest` · `McpServerDataPlaneBoundaryTest` · `McpUserSurfaceIdentityTest`
<!-- /generated -->

#### MSF-DC2 · tools/list on DATA
- **Applies to**: the tools this person may call (MSF-ID8)
- **Rule**:
  - `RegisterVoc(workflowId, content)`: leaves a VOC on an answer of the caller's own (VOC-C12); it stores nothing until the
    person confirms the form showing the text (MSF-C8). Its description fixes when to offer it. It is offered only where chat is on.
  - `ListTables(query?)`: names and descriptions of queryable tables; with `query`, only those whose name or description contains it.
  - The query agent's tools `GetTableSchema`, `ExecuteSql`, `RetrieveCodeMapping`, only those linked to the SQL_AGENT step
    (MSF-ID9). No document tool stands on this surface: documents are found and read by the Document Index functions inside
    `ExecuteSql` (DOC-C1, DOC-C3).
  - No computation tool. The factors and probability of a 0/1 outcome and the breakdown of a change are SQL the caller writes
    in `ExecuteSql`, calling the system's functions only for what the engine cannot compute (`analysis_functions.md` AF-I1;
    ADR [q4zt8n](../adr/q4zt8n-computation-on-a-stored-result-is-a-table-function-in-assembly-sql.md)), over its own kept
    results (MSF-ID9). An outside orchestrator computes anything else in its own Python. Filling an answer's numbers is not analysis: every consumer
    needs it and it is where an outside orchestrator goes wrong, so `MakeDataResponse` stands here (ADR 01qlmk).
  - `MakeDataResponse(template, tables)`: the caller's answer sentence with QUVI's values in it (ADR 01qlmk). `tables` lists
    SELECTs (`sql`) the caller ran with `ExecuteSql`, read as
    `table1`, `table2`, …; `template` leaves each number as a Python f-string hole over them. In a table of exactly one row a
    column is that row's value (`{table1['total']}`): an aggregate SQL returns that shape and there is one value it can mean.
    With no row, or with several, it names no value and the hole is refused. A share or a rate of change whose difference is
    not in parentheses (`a - b / a * 100`) is refused too (`MISSING_PARENTHESES`): it computes, but to a number the sentence
    does not mean. Every hole is evaluated over
    **all** rows — never a leading sample — read as the person reads them elsewhere, through `ExecuteSql`'s gate. A date or
    time cell is filled as the wall-clock date and time the source holds, never moved by a time zone. A
    SELECT is accepted only where `ExecuteSql` itself is listed for that person (MSF-ID9), so this tool opens no door
    `ExecuteSql`'s Tool Policy closed, and only once the caller has read its
    rows in that MCP session — `ExecuteSql` ran it, spacing and a trailing `;` aside — so
    numbers the caller typed into a SELECT never come back as values QUVI filled (a session-less request keeps no such
    record and is not checked). A SELECT that reads no table (no FROM, only `DUAL`, a literal `VALUES` or `UNION ALL`) is
    refused before it runs even when `ExecuteSql` ran it — its values were typed, not read; a SELECT that names any
    table is not told apart this way. Returns `text`. A hole that cannot be
    filled fails the whole call (nothing is half-filled), and the failure is a lint report (ADR h4v8dn): `error:
    TEMPLATE_NOT_FILLED` and one `problems` entry for every failing hole — `hole`, `expression`, `rule` (a closed set;
    `FRAME_OPERATION` for a row filter), `message`, `fix` and an `example` written with that hole's own table and column and no
    cell value — with each table's `rowCount` and `columns`. The third failure on the same tables by the same person (the SQL text, whatever the template says) also carries `giveUp`: stop calling the tool, then, by
    the SQL_AGENT node's `dataResponseFallback`, answer from the rows held and say QUVI did not compute the figures (on), or
    state no figures and say they could not be computed (off, the default). It blocks no later call. The row ceiling bounds
    the rows of all `tables` together, not each one, and a call above it is refused, since a prefix gives a wrong number;
    `tables` takes at most 10 entries. The definition carries `_meta.ui.resourceUri`
    `ui://quvi-data/data-response`: `resources/list` and `resources/read` on this surface serve that MCP Apps card
    (`text/html;profile=mcp-app`, no outside resources), which draws `structuredContent` (`text`, the filled `parts` with each
    hole's expression, the source `tables`) for clients that render it.
  - The Data Endpoint tools `CreateDataEndpoint`, `UpdateDataEndpoint`, `CallDataEndpoint`, `ReadDataEndpoint`,
    `ListDataEndpoints`, `DeleteDataEndpoint` (§8a), and after them the person's own endpoints kept as tools (MSF-IR9).
  - The notification tool `SendNotification` (§8c).
  - `ListStarterQuestions()`: the caller's Universe's Starter Questions as their empty chat screen would show them, and
    `redrawable` (SQ-C9). It is a read, marked for the screen only (MSF-DC4): the model reads the same sentences as
    prompts (MSF-DC5).
  - `ReadAuditLog`: an operator tool of that name — the same definition and the same read of quvi-data's Audit Log
    (AU-C4), with no Branch. Listed only to a person who reads the Audit Log, on every deployment with this surface, so
    that a quring turn, which attaches this surface alone, reads quvi-data's record beside quring's (AU-C14). It
    is a read.
  - `ExportAuditLog(view?, actor?, actionKind?, target?, from?, to?, allowed?, channel?, format?)`: the Audit Log's lines
    as a file, handed out as a `resource_link` (AU-C15). Listed only to a person who reads the Audit Log (AU-C4), on
    every deployment with this surface. It is not app-only: a person's agent and an
    outside system that collects the record call it alike. It is a read.
  - The screen tools (§8f).
- **See**: MSF-I14 (no tool on this list runs an LLM)
- **Why**: the surface is the query agent's tools plus what the data they return is used for; the client writes the SQL and
  chooses what to call.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#ownTools` · `McpDataResponseTool#call` · `McpDataResponseTool#definition` · `McpServerController#skills` · `McpVocCatalog` · `Nl2sqlResultRowsService#leadingRowsAsViewer` · `Nl2sqlResultRowsService#pageAsViewer`
- **Tests**: `FillFailureCounterTest` · `McpDataResponseToolTest` · `McpDataSurfaceGenericClientTest` · `McpServerDataPlaneBoundaryTest` · `Nl2sqlResultRowsServiceTest` · `TemplateProblemsTest`
<!-- /generated -->

#### MSF-DC3 · tools/call on DATA
- **Applies to**: every tool result on DATA
- **Rule**: the result is one `content` (text) item; a tool that declares an `outputSchema` (MSF-DC4) carries the same
  JSON in `structuredContent` too on every successful result. `MakeDataResponse` is the one whose two differ: `content` holds `text` and a `notice` for the model,
  `structuredContent` holds `text`, `parts` and `tables` for the card; both carry `notices.access` when a table read
  through SQL was shaped (AS-C2), and the model's `notice` never reaches the card. A tool failure is `result.isError` (MSF-T3). No tool has a server-side wait that ends in a partial answer (the caller has its
  own timeout).
- **Why**: text for any client, structure for those that read it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#structured` · `McpToolSupport`
- **Tests**: `McpDataResponseToolTest`
<!-- /generated -->

#### MSF-DC4 · The data surface marks its tools by MCP's standard fields, for every client alike
- **Applies to**: every tool on `tools/list` of DATA, and the data half of the one door (§8j)
- **Rule**:
  - **Hints**: every tool of the product carries the MCP `annotations`. The query agent's tools carry the seed's
    (MSF-C10's rule); the surface's own: `ListTables`, `MakeDataResponse`,
    `ListDataEndpoints`, `ReadDataEndpoint` (MSF-IR12), `ListStarterQuestions`, `ExportAuditLog` and the screen's reads are reads; the Data Endpoint writes, `CallDataEndpoint` and a person's endpoint tools (an endpoint may hold a
    write, MSF-IR10), `SendNotification`, `RegisterVoc` and the screen's writes are not, and state `destructiveHint` and
    `idempotentHint` too. `SendNotification` is the one with `openWorldHint` true: it reaches people.
  - **Output schema**: `MakeDataResponse` declares the card (`text`, `parts`, `tables`).
    Every successful result of such a tool carries `structuredContent`, and any `structuredContent` it carries — a
    refusal's `errorCode` included — fits the schema.
  - **Who calls it**: `_meta.ui.visibility` is `["model", "app"]` on the tools a data workspace screen calls as well
    as the model (`ListTables`, `GetTableSchema`, `RetrieveCodeMapping`, `ExecuteSql`) and `["app"]`
    on `ListStarterQuestions`; the screen tools carry their own (MSF-SC1). A tool without the mark is the model's.
  - **SQL arguments**: every string argument that takes SQL text — named `sql` on this surface, nested ones
    (`MakeDataResponse`'s `tables[].sql`) included — carries `contentMediaType: application/sql`.
  - A mark a tool already carries (the card's `_meta.ui.resourceUri`, a screen tool's visibility) is kept.
- **Also**: no deployment setting gates these marks: they describe the tools as they are and change no call.
- **See**: MSF-C10 · MSF-SC1 · MSF-DC3 · MSF-DC5
- **Why**: an agent attached to this surface must be able to behave as QUVI's own does — draw a result as a table, page
  its rows, show SQL as SQL, ask before a write, let a screen call the workspace's tools — from the standard fields,
  without knowing a tool's name. Knowledge kept only in one agent's code by tool name makes every other client behave
  differently on the same server.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataToolMetadata` · `McpDataToolRouter#call` · `McpDataToolRouter#listTools`
- **Tests**: `McpDataEndpointServiceTest` · `McpDataResponseToolTest` · `McpDataSurfaceGenericClientTest` · `McpDataToolMetadataTest`
<!-- /generated -->

#### MSF-DC5 · Prompts on DATA are the person's Starter Questions
- **Applies to**: `prompts/list` and `prompts/get` on DATA, and on the one door beside the `branch` prompt for those who
  read curation
- **Rule**:
  - `prompts/list` gives the caller's Universe's Starter Questions as their empty chat screen would show them, in order
    (SQ-C1): one prompt per sentence, without arguments, its `title` the sentence, its `name` derived from the sentence
    (the same sentence has the same name on every call). `_meta["com.daquv.quvi/redrawable"]` says whether reading again
    may draw other sentences.
  - `prompts/get` of a listed name gives one user message, the sentence. A name not in the caller's current list — a
    drawn sentence that a redraw replaced, or another Universe's — is `-32602`, telling the client to read the list again.
  - The Universe comes from the token, never the request. A list that cannot be read is empty, not an error (SQ-I3).
- **Also**: no deployment setting gates it, unlike `ListStarterQuestions` (SQ-C9): prompts are a person's slash commands
  and the empty conversation's first questions, not a tool the model can call, so serving them changes no model's
  catalog.
- **See**: SQ-C1 · SQ-C9 · SQ-C12 · MSF-C5
- **Why**: any client that draws an empty conversation — quring's or another — gets the same first questions
  through MCP's standard place, and a person in a terminal client gets them as slash commands.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController#starterPromptGet` · `McpStarterQuestionPrompts`
- **Tests**: `McpDataSurfaceGenericClientTest`
<!-- /generated -->

#### MSF-DC6 · A Semantic Layer component has an address, and the address is read as the person who reads it
- **Applies to**: `resources/list`, `resources/templates/list` and `resources/read` on DATA and on the one door, and the
  results of `ListTables` and `GetTableSchema` — where `quvi.mcp-server.component-addresses-enabled` is on
- **Rule**:
  - A Semantic Table, Semantic Column, Expression or Join is at `quvi-data://<Universe id>/<kind>/<name>` — `tables/<table>`,
    `tables/<table>/columns/<column>` (a Semantic Column lives under the Semantic Table that has it), `expressions/<name>`,
    `joins/<name>`; for instance `quvi-data://3/tables/Orders/columns/amount`. A name is the Semantic Layer's own, never a
    Physical name, and is percent-encoded as UTF-8, so `Sales Orders` is `Sales%20Orders`; only that spelling is an address.
    The Universe is named by its id: a Universe's name is a label an operator changes and two may share. An Expression or
    Join without a name has no address. The address names no Version, Branch or checksum.
  - `resources/read` gives the component as one JSON text. It is read as the person the token stands for, from the Version
    their connection reads (its Branch, else main), with what `GetTableSchema` applies to them — Access Rules, column
    visibility and Tool Policy. A Semantic Table closed to them, a Semantic Column hidden from them, and an Expression or
    Join that uses either are not there. Reading again reads the present value; nothing is stored with a citation, so
    an answer that cites an address carries no value and a person with other rights who opens it reads their own.
  - An address that names nothing, another Universe's, one this person may not read and one not in the spelling above get the
    same "resource not found" (`-32002`) and no hint which it was; which goes only to an Audit Log line `resource.read`, as
    MSF-SC9. A read that succeeds leaves that line too.
  - `resources/list` names the Semantic Tables, Expressions and Joins the person may read; a Semantic Column comes in its
    Semantic Table's content. `resources/templates/list` gives the four shapes. `ListTables` and `GetTableSchema` carry a
    `uri` on each table, column, Expression and Join they show — an added, read-only field.
  - Not served: Code Mapping, Document, Gold and context.
- **Also**: where the setting is off, the tool list, every result and every refusal are those of a deployment without it, and
  an address is an unknown resource.
- **See**: MSF-SC9 · MSF-IC1 · MSF-ID15 · MSF-ID16 · MSF-DC2
- **Why**: an answer given where one server runs the agent (quring) may cite a component another server holds (quvi-data),
  so the reference has to cross servers. An address is the one MCP already uses for skills and files, and because the
  value is read by whoever opens it, a citation can neither leak a value to a person who may not read it nor go
  stale in the answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpComponentResources` · `SemanticLayerAddress`
- **Tests**: `McpComponentResourcesDoorTest` · `McpComponentResourcesTest` · `SemanticLayerAddressTest` · `ToolAnswersCarryComponentAddressesTest`
<!-- /generated -->

## 8a. Data Endpoint tools (part of `/mcp/data`)

**The outside agent writes the screen code on its side; quvi-data only gives the data path that screen calls.** quvi-data neither stores nor
renders the report. A **Data Endpoint** turns a SELECT into a handle (`endpointId`) that returns the latest rows when called, through
an MCP tool call rather than an HTTP URL. The six tools stand on the data surface itself (§8), with the same identity (MSF-ID1,
MSF-ID3, MSF-DC1) and the everyone floor. Decided in ADR r8t3wn and ADR p4k9dm (surfaces merged); auth in ADR sy6j5m;
parameters and Saved SQL in ADR k7pq2w; sharing in ADR vaaem8.

#### MSF-IR1 · A Data Endpoint is how an app outside the report screen gets the latest rows
- **Applies to**: `CreateDataEndpoint`, `UpdateDataEndpoint`, `CallDataEndpoint`, `ReadDataEndpoint`, `ListDataEndpoints`, `DeleteDataEndpoint`
- **Rule**: apps running outside quvi's screens (artifacts, canvases) cannot use the report screen's data channel (CR-I5).
  `CreateDataEndpoint` registers a SELECT and returns an `endpointId`, with a few sample rows to code against and a `notice`
  that a chart's or table's rows come from the endpoint, never from those samples (the same weight as
  `MakeDataResponse` carries for numbers, ADR 01qlmk); the app calls `ReadDataEndpoint` whenever it needs the rows
  of that moment (MSF-IR12); `UpdateDataEndpoint` replaces the whole definition under the same `endpointId`; list and delete are
  `ListDataEndpoints` and `DeleteDataEndpoint`, and deleting a report also deletes the endpoints only it embedded (CR-I28).
  Its owner may share it, so that others call it as themselves (MSF-IR2, MSF-IR11). An endpoint the person asks to keep
  as a tool is also listed under its own name (MSF-IR9). An endpoint may also hold a write, approved when it is made and run unasked on each call (MSF-IR10), by `CallDataEndpoint` alone; what follows here is about one that reads, which `ReadDataEndpoint` and `CallDataEndpoint` run alike.
  An endpoint is a Saved SQL row (`source=ENDPOINT`), which holds the SQL and its parameters (MSF-IR8), its owner, source and
  times, and the endpoint's own values (its id, tool name, title and description, write approval); its question is long text
  in text_store. That Saved SQL shows in no list and no report cleanup touches it; it goes with its owner's
  account. An endpoint that kept its SQL in its own slot (before endpoints used Saved SQL) became such a row at upgrade, holding the SQL it ran, with no parameters.
  - **Every call reruns as the caller (MSF-IR2), except the owner's kept result.** The owner, calling with no parameter
    values, may ask for the rows they kept last (`read`: no run, unless nothing is kept or the definition or its source
    changed since) or run and keep anew (`refresh`). A refresh no person waits for — a Conversation Trigger's — asks for
    `scheduled` instead: it is `refresh` under CR-C27's rows. Outside the deployment's time window, while the endpoint's
    execution source already runs as many background refreshes as the per-source limit allows (counted with the reports'
    auto refreshes), or when the watched tables it is given that the endpoint's SQL reads have the watermark of the kept
    result, it runs nothing and answers why, keeping the last result; the watermark expression is derived from the
    Semantic Layer at each call, as CR-C27's are. A failed run keeps the last result. Anyone else, and any call with
    values, runs as usual and keeps nothing: a person the endpoint is shared with never gets the owner's rows (CR-I20),
    and values give that call's rows, not the kept ones (CR-I9). The kept result is the endpoint's and goes with it, and
    holds at most 10,000 rows of the result however many it had. An endpoint made from a moved report's dataset (QAP-C11) holds, instead of a result, a mark naming that report and dataset. The owner's first `read` turns it into the kept result without a run: the rows are the report's stored rows for its owner (its canonical snapshot, never a viewer's or a value's slot), masked as a run's rows are, the first 10,000 with `rowCount` the total and `truncated` set where rows follow, `executedAt` the time the report stored them (so windows over it join as over any kept result). The mark is not read for anyone but the owner, when the report is not the owner's or was deleted, when its dataset now holds other columns than the mark names, or when the rows cannot be read; the call then runs as above and keeps its own result. Updating the endpoint's definition drops the mark. Registration and update run it once with the defaults and keep
    nothing that fails. The execution source is fixed then by UNI-C6's rule (the source an answer item ran on, else the one
    its tables route to, else the default), so a later change of default source still sends the same endpoint to the same DB.
    As on the report screen (CR-I9), whether to read the kept rows or refresh them is decided by the calling app.
  - **An execution failure is an error, never an empty result**: an empty table reads as "no data", so broken SQL would show
    silently as an empty chart.
  - **Rows go out masked at the strictest level**, the one for ordinary users: the tool does not know who opened the receiving app.
    Rows per call: default 200, at most 1000; `truncated` says when rows follow the ones returned.
  - **A result larger than one call is read in windows, each cut from a result that does not move under the reader.**
    `offset` (0 to 9,999) skips rows before the `limit` rows returned; `rowCount` stays the result's total, so a caller reads
    on from `offset` plus the rows it got until `truncated` is false. A call reaches only the first 10,000 rows of a result:
    an `offset` at or past 10,000 is refused and nothing runs, and a result of more rows says so in `rowCount` — a caller that
    needs every row fails saying how many there are, it is never handed a short result as if it were whole. Naming `offset`
    makes the answer carry `offset` and `resultId`, which is the same on every window of one result and different when the
    result under the next window is another one, so a caller joins windows only while it is the same and otherwise reads again
    from 0:
    - **The owner's kept result** (`snapshot`, no values): it holds up to 10,000 rows, each window is cut from it and runs no
      SQL, and `resultId` is when it was kept. A kept result that holds fewer rows than a window needs — kept before it held
      10,000 — is run and kept anew by `read`, as when nothing is kept.
    - **Any other call** (values, anyone but the owner, no `snapshot`): each window runs the SQL again in full as the caller and
      keeps only its own rows. `resultId` is a signature, keyed by a secret of the server, over every row of that run in
      order, so it differs when a row changed or the rows came in another order. The statement is never rewritten, so no
      ORDER BY is added: a statement that does not return its rows in one order on every run never agrees with itself and the
      read fails until the statement orders them.
    - **Masking and Access Rules are the first page's on every window** — each is a run as the caller, whose rows are shaped
      and masked before any is kept, and `notices.access` and `accessRules` come on each window as on the first page. The
      signature is over the rows before masking and never leaves the server's key, so it says nothing of a masked value.
    - **Cost**: each window is a call. A result of R rows read in full takes up to ceil(R / 1000) calls, at most ten. For the
      owner's kept result none of them runs SQL; for any other each runs the full SQL (MSF-ID11), so a heavy statement is paid
      per window.
  - **Results are never gathered in the heap.** As on the report run path (CR-I24), rows stream in batches, only the rows of
    the window are kept (the owner's keeping run keeps up to 10,000), and counting runs to the end, so `rowCount` is the
    result's total, not the rows returned. A source that knows the total in advance (BigQuery) fetches no further pages once
    the window is in, unless `offset` is named — the signature is over every row. The run at registration is the same (it
    keeps a few sample rows). The SQL reruns in full on every call, so a result at or above the threshold
    (`largeResult`, MSF-ID11) is slow on every call, and the registration response says so in a `warning` too.
- **Why**: writing and rendering screen code is done better by whoever builds the artifact or canvas; quvi-data's part is keeping SQL
  rerunnable while guarding permissions and masking. The endpoint is its Saved SQL row rather than a slot or a row of its own,
  so its owner, source and times live in one place (DL-I20). The
  streaming rule follows the report dataset path (people write the SELECT, the customer changes the data) so the 16.56 million-row
  incident of 2026-10-16 (CR-I24) cannot recur here; `limit` is not spliced into the SQL because statements are never rewritten,
  and counting to the end keeps `truncated` and `largeResult` true. Whether artifacts can call this tool is open (Appendix). The mark, not the rows, is what a move writes because a kept result is only read against the sentence it was kept for and leaves only masked, and both are known to quvi-data alone; a first value read at the first open is the report's last rows as the owner saw them, where a run would show the rows of that moment.
  Windows over a kept result or a signed re-run, not a result held for the reader: a held result for a viewer who is not the
  owner is rows stored per reader with an expiry, which is a table of its own (DL-I20), for a read that is over in seconds,
  and the report screen's own per-viewer slot (CR-C6) showed what that costs. A re-run cannot promise the same rows each
  time, so the signature turns "the data moved" into a read that fails or starts again, never one joined from two results.
  The ceiling is ten calls: the app that reads a result in full keeps all of it in its page as the report screen did, the
  kept result is one text read whole on every window, and each window of any other call runs the full SQL again, so a
  result of tens of thousands of rows is narrowed in its statement, as the large-result warning already says.

<!-- generated: spec-links — do not edit -->
- **Code**: `DataEndpointReportRows` · `FederationQueryExecutor#executeShapedStreaming` · `MaskedHeadRunner` · `McpDataEndpointService` · `McpDataEndpointStore` · `ReportDatasetMasker#forAgent` · `ResultDigest`
- **Tests**: `McpDataEndpointServiceTest`
<!-- /generated -->

#### MSF-IR2 · A Data Endpoint runs as whoever calls it, and only its owner changes it
- **When**: a Data Endpoint tool call names an `endpointId`, or `tools/call` names an endpoint's tool (MSF-IR9)
- **Evaluation**: first matching row, top to bottom

| # | Condition | call | show | change |
|---|---|---|---|---|
| 1 | the caller owns the endpoint | yes, as the caller | yes, in `ListDataEndpoints` | yes |
| 2 | the endpoint is shared to the caller (MSF-IR11) **and** the caller stands in its Universe | yes, as the caller | yes, marked with its owner and visibility | no; fail the call saying only its owner changes it |
| 3 | otherwise | no; the same response as a nonexistent one | no | no; the same response as a nonexistent one |

- **Also**:
  - "As the caller": the sentence and its execution coordinate (the Saved SQL and its DB Source) are the owner's; the run is
    the caller's — their Tool Policy for `CallDataEndpoint` (`ReadDataEndpoint` follows it, MSF-IR12), Access Rule and masking (MSF-IR1). Nothing of
    the owner's permissions enters the rows. A caller is not asked to have `ExecuteSql` open, even for a SELECT its owner
    wrote (MSF-IR3 row 1).
- **Why**: permission travels with the run, not the sentence, so a shared endpoint shows each caller only what that caller
  may see — the line shared reports and shared Saved SQL already hold (CR-I20, CR-I22). Sharing is the owner's consent to
  the sentence, which is why `ExecuteSql` is not asked again: a shared report's viewer is not asked for it either. An
  endpoint not shared stays the owner's, existence included.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#delete` · `McpDataEndpointService#notOwned` · `McpDataEndpointService#run` · `McpDataEndpointService#storedOf` · `McpDataEndpointService#update` · `McpDataEndpointStore#load` · `McpDataEndpointStore#loadCallable`
- **Tests**: `DataEndpointWriteIsApprovedOnceAndCalledUnaskedTest` · `McpDataEndpointServiceTest` · `McpServerDataEndpointBoundaryTest`
<!-- /generated -->

#### MSF-IR3 · A Data Endpoint's SQL is a SELECT the caller wrote, or a stored answer item of the caller's own
- **When**: `CreateDataEndpoint` or `UpdateDataEndpoint` receives its source
- **Evaluation**: first matching row, top to bottom

| # | Condition | register |
|---|---|---|
| 1 | a SELECT the caller wrote (such as one tried with `ExecuteSql`), while `ExecuteSql` is open to the caller (Tool Policy allows it and it is linked to the SQL_AGENT step) | yes, after it passes the report screen's gates under the caller's identity |
| 2 | an item of a stored answer of the caller's own (`workflowId` with `index`; the advertised schema offers `sql` only) | yes; the server reads that answer's stored body (before Access Shaping) |
| 3 | a Saved SQL of one of the caller's own reports (`savedSqlId`, given alone), whether or not `ExecuteSql` is open to the caller | yes; its statement and declared parameters as stored, and it runs on the DB Source that Saved SQL was saved on — the derivation of the other rows applies only where it recorded none |
| 4 | otherwise | no; refuse, including another person's turn or Saved SQL, and the caller's own Saved SQL a report did not make |

- **Also**: the same holds for `UpdateDataEndpoint`. `parameters` come only with row 1: an answer item has no `{{name}}` places,
  and a Saved SQL brings its own. Its date expressions computed on each run stay places in the statement, not declarations.
- **Why**: taking another person's turn would move what someone saw under their permissions into one's own endpoint. A SELECT is
  accepted because the data surface's direct write (§8) already takes raw SQL, so there is no reason to block endpoints alone (ADR m8qx2c);
  for the same reason a person `ExecuteSql` is closed to gets row 4, or the endpoint would step around that Tool Policy.
  Row 3 does not ask for `ExecuteSql`: it is not new SQL but what the caller's own report screen already ran under the
  caller's permissions, so it steps around no Tool Policy — the same reasoning as row 2 — and a person who saw a report's
  data before still sees it once the report is moved. That is why it takes only Saved SQL a report made: one saved from
  a conversation or an endpoint's own would let a person `ExecuteSql` is closed to make an endpoint from SQL no gate
  passed. Row 3 takes the DB Source from the Saved SQL's record, not from the caller and not by deriving it again: a
  report moved to an App must read where the report read (CR-I21), and in a Universe with several DB Sources the
  statement's tables may point elsewhere.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#save` · `McpDataEndpointSqlSource#fromSavedSql` · `McpDataEndpointSqlSource#resolve` · `Nl2sqlResultStorageService#readCanonicalSql`
- **Tests**: `McpDataEndpointServiceTest`
<!-- /generated -->

#### MSF-IR4 · Each CreateDataEndpoint, UpdateDataEndpoint, CallDataEndpoint or ReadDataEndpoint call is one REPORT turn row
- **Applies to**: `CreateDataEndpoint`, `UpdateDataEndpoint`, `CallDataEndpoint`, `ReadDataEndpoint`, `ListDataEndpoints`, `DeleteDataEndpoint`
- **Rule**: create, update and call (`CallDataEndpoint` or `ReadDataEndpoint`) each record one REPORT turn (the workflow kind) that shows in the operator trace. With no LLM there is
  no generation, so **the node state is the call's input and output** (tool name, arguments, result, failure). List and delete are
  recorded only in the Audit Log. The turn and the Audit Log line are the caller's; a call of an endpoint shared to the
  caller (MSF-IR2 row 2) also names the endpoint's owner in both.
- **Why**: calls that run SQL must be traceable like other turns; list and delete run none. Naming the owner lets a trace of
  someone's call lead to the sentence they ran, which is not theirs.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#sharedOwnerOf` · `McpDataEndpointToolService#callTool` · `McpDataEndpointToolService#sharedOwnerShown` · `ReportWorkflowTracker#runSync`
- **Tests**: `McpDataEndpointAuditTest` · `McpDataEndpointTraceTest` · `McpServerDataEndpointBoundaryTest`
<!-- /generated -->

#### MSF-IR5 · The Data Endpoint tools share one `tools/list` with the data surface
- **Applies to**: exposure of the Data Endpoint tools
- **Rule**: no separate surface. Tool Policy applies the data surface's policy (`quvi-data:<tool>`) first; a deployment that wants
  read only turns off `CreateDataEndpoint`, `UpdateDataEndpoint` and `DeleteDataEndpoint` by policy. Policies stored under old names
  (`quvi-nl2sql:<tool>`, `SaveQuery` and the like) move to the new names at startup. `ReadDataEndpoint` has no policy of its own:
  it is judged by the policy of `CallDataEndpoint` (MSF-IR12).
- **Why**: the tools are useless alone, since the SQL to store comes from the data tools; a surface usable only when a client
  connects it together with another is not a surface.

<!-- generated: spec-links — do not edit -->
- **Code**: `DataSurfaceNameMigration` · `McpDataEndpointToolService` · `McpDataPlaneService#catalog` · `ToolPolicyService#forSurface`
- **Tests**: `DataSurfaceNameMigrationTest` · `McpDataEndpointCatalogTest`
<!-- /generated -->

#### MSF-IR6 · Registrations, updates and deletions by the same person queue
- **Applies to**: `CreateDataEndpoint`, `UpdateDataEndpoint` and `DeleteDataEndpoint`, and the endpoints a report deletion
  deletes (CR-I28)
- **Rule**: the same person's registrations, updates and deletions run one at a time, because a registration picks a
  tool name no other endpoint of the person holds before it adds one. Each one holds the queue until its write has committed; the endpoints a report deletion deletes queue the
  same way, after that deletion has committed. Session and identity: decide: one session belongs to one person, pinned at
  `initialize` (MSF-ID1) / one session is used by many people, identity set by each call's header and none held in the
  session.
- **Why**: two registrations choosing at once would each find the same tool name free and both take it, and an update that
  ran while its endpoint was deleted would write to a row being removed.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#delete` · `McpDataEndpointService#save` · `McpOAuthAuthenticationStrategy#authenticate`
- **Tests**: `ReportDeleteRemovesItsDataEndpointsTest`
<!-- /generated -->

#### MSF-IR7 · quvi-data never takes in or stores screen code
- **Applies to**: every surface
- **Rule**: quvi-data has no draft, file, save or open tools for screen code. An agent writes the HTML itself and
  `WriteFile` inserts a Data Endpoint's masked rows into the document (MSF-IO8).
- **Why**: storing and rendering apps is not quvi-data's part (MSF-IR1).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointCatalog` · `McpDataPlaneService#catalog` · `McpServerToolService`
- **Tests**: none
<!-- /generated -->

#### MSF-IR8 · A Data Endpoint's parameters take only the values they declare
- **Applies to**: `parameters` of `CreateDataEndpoint` and `UpdateDataEndpoint`; `params` of `CallDataEndpoint`
- **Rule**:
  - The caller marks each place in its SELECT and declares it: DATE `{{name}}`, DATE_RANGE `{{name_start}}` and
    `{{name_end}}`, STRING_ENUM `'{{name}}'` with its allowed values, INTEGER `{{name}}` with its `min` and `max`, STRING
    `'{{name}}'` with its `maxLength` (CR-I3). Each has a default, which fills its place at registration and in any call that
    leaves it out. At most 10 parameters, 500 values of at most 100 characters each; a STRING's `maxLength` is at most 100.
  - Registration refuses, keeping nothing: an unknown type, a name used twice (a DATE_RANGE also takes `_start` and `_end`),
    a declared place missing from the SQL, a STRING_ENUM or STRING place that is not a string literal of its own, an INTEGER
    place inside a string literal, a value with a quote, backslash or control character, a default not among the values, not
    a date, outside its bounds or longer than its `maxLength`. Other `{{…}}` stay date expressions evaluated on each run.
  - A call's value is checked against its declaration before anything runs (CR-I4): an unknown name, a value outside the list,
    a date that is not yyyy-MM-dd, half a range or a start after its end, a number that is not whole or lies outside its
    bounds, a text longer than its `maxLength` or holding a quote, backslash or control character is refused with the name and
    reason, never replaced by the default. A date is written into its place in the default's digits (yyyyMM, yyyy, …).
  - The registration, update, call and list responses carry `parameters`, the JSON Schema of `params` (`enum`, `format: date`,
    `minimum`, `maximum`, `maxLength`, `pattern`, `default`). The list also carries `declarations`, each declaration as registration takes it,
    so the owner can make the endpoint again elsewhere (QAP-C18) — the schema writes a date's default as yyyy-MM-dd and loses
    the digits its place is written in.
  - These are the Saved SQL's parameters (CR-I3). Saving a Canvas draft that embeds the endpoint copies the template and its
    parameters into the report's own Saved SQL instead of saving the default-filled statement (CR-C4).
- **Why**: the values come from an LLM and go into the SQL text, so the declared range is the injection boundary. Without
  statement binding, a value whose characters cannot end its string literal, or a whole number outside any literal, is the
  line that holds while statements are never rewritten (MSF-IR1). Silently falling back to the default would show the app
  rows it did not ask for.

<!-- generated: spec-links — do not edit -->
- **Code**: `FormatFieldResolver#validateOverrides` · `McpDataEndpointService#run` · `SavedSqlParameters#parse`
- **Tests**: `EndpointSavedSqlIsolationIntegrationTest` · `McpDataEndpointServiceTest` · `SavedSqlParametersTest`
<!-- /generated -->

#### MSF-IR9 · An endpoint kept as a tool is listed for whoever may call it, under a name that never changes
- **Applies to**: the `tool` of `CreateDataEndpoint` and `UpdateDataEndpoint`, and the data surface's `tools/list` and
  `tools/call`
- **Rule**:
  - The caller gives `tool` (a title and a description) only when the person asks to keep the endpoint as a tool. On
    `UpdateDataEndpoint`, `tool` left out keeps it as it is, a new `tool` changes its title and description, and `null`
    takes it off the list; the endpoint stays.
  - Its name is `ep_` and the title made into a URI name by MSF-IC3's rule, at most 64 characters; a name the same owner
    already uses takes `-2`, `-3`, …. The name is fixed when the endpoint first becomes a tool: changing the title keeps it.
  - `tools/list` adds, after the other Data Endpoint tools and only while the person's Tool Policy lets them call
    `CallDataEndpoint`, first the person's own tools, then the tools of endpoints shared to them (MSF-IR2 row 2) in the
    order they were shared to them. A shared tool whose name the list already holds is left out, and so is any shared
    tool past the 50th. A tool left out is still called by its `endpointId` with `CallDataEndpoint`, and
    `ListDataEndpoints` says it is not listed. Each listed tool takes the endpoint's parameters (MSF-IR8) and `limit` as
    its arguments, so no parameter may be named `limit`; its description is the owner's, followed by what the call
    returns.
  - `tools/call` on a listed name is `CallDataEndpoint` on that endpoint as the caller: the same Tool Policy, Audit Log
    line, REPORT turn row (MSF-IR4) and masking (MSF-IR1). A name not in the caller's list is an unknown tool.
  - The registration, update and list responses carry `tool` (`name`, `title`, `description`). A response that makes or
    changes a tool also says when clients see it: a client sees the change only after it reconnects, since the surface
    does not announce `tools.listChanged`.
  - An endpoint holding a write is listed only once approved (MSF-IR10). Its tool takes its parameters and no `limit`,
    and its description says first that it changes data and that each call runs it at once, asking no one.
- **See**: MSF-IR2 (who calls) · MSF-IR5 (one `tools/list`) · MSF-I12 (the server advertises every tool) · MSF-IR10 ·
  MSF-IR11 (sharing)
- **Why**: an endpoint behind `CallDataEndpoint` carries no text saying when to use it, so an agent that has not just made
  it does not reach for it; a tool of its own carries that sentence and its arguments, for a person it is shared to as much
  as for its owner. A name that never changes lets a client that saved it keep calling it, so a clash is settled by leaving
  the later tool out, never by renaming one; the person's own tools come first because they are the ones the person
  named, and earlier shares before later ones so a new share never pushes a listed tool out.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#slug` · `McpDataEndpointService#endpointOfTool` · `McpDataEndpointService#listedTools` · `McpDataEndpointService#toolsOf` · `McpDataEndpointStore#listSharedTo` · `McpDataEndpointStore#setTool` · `McpDataEndpointToolService#callEndpointTool` · `McpDataEndpointToolService#listTools` · `McpDataToolRouter#offers`
- **Tests**: `DataEndpointWriteIsApprovedOnceAndCalledUnaskedTest` · `McpDataEndpointServiceTest`
<!-- /generated -->

#### MSF-IR10 · A Data Endpoint may hold a write, approved when made and run unasked on each call
- **Applies to**: `CreateDataEndpoint` and `UpdateDataEndpoint` given a statement that is not read-only (SX-C3), and every
  call of such an endpoint (`CallDataEndpoint`, its tool)
- **Rule**:
  - Making or editing one runs nothing and takes no sample: the response carries `confirmRequired`, the write breakdown
    and SQL_BRIEF summary, the declared parameters, `resultRowCap` and when it became pending, never rows. It waits
    PENDING, cannot be called, and is asked of the person by the caller's way to ask (MSF-C8, the chat card) — SX-C9
    decides when it is refused, kept, approved or removed.
  - Only a person holding the Universe Admin or the System Admin role makes, edits or approves one, and it is called
    only while its owner still holds one (SX-C9 rows 2 and 6).
  - `ListDataEndpoints` shows its `write` state: PENDING with when it will be removed, or ACTIVE with who approved it and
    when.
  - A call asks no one: it runs at once and answers `applied`, the message and the rows each statement changed, never
    `confirmRequired`. Over the result row cap the run rolls back whole and `applied` is false (SX-C10). This holds on
    every channel — an outside MCP client, an App, a report's `quvi.write`.
  - Whoever may call it (MSF-IR2) runs it as themselves; the approval stays the one its owner gave when it was made, and
    a person it is shared to never approves it. Its values are MSF-IR8's, checked before anything runs. A report calls
    only the writes its own document embeds (CR-C41).
- **See**: SX-C9 · MSF-C8 · MSF-IR2 · MSF-IR8 · MSF-IR9 · CR-C41
- **Why**: an app outside quvi needs writes, and a Data Endpoint is its shape (ADR kbamkg). The statement is reviewed
  once, by an operator who sees its write breakdown; after that the caller's authentication, their own permissions and
  the declared values are what each call needs, so a question on every press would only stand between the person and
  the button they pressed (ADR knwbbb). The run is the caller's, so a write shared to many runs under each caller's own
  permissions (ADR vaaem8), and the statement they run is one the deployment let stand, not one any person put out.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#callWrite` · `McpDataEndpointService#requireCallableWrite` · `McpDataEndpointService#runWriteCall` · `McpDataEndpointService#saveWrite` · `McpDataEndpointService#writeNode` · `McpDataEndpointToolService#requireOpen` · `McpPersonDecision#endpointWrite`
- **Tests**: `DataEndpointWriteIsApprovedOnceAndCalledUnaskedTest`
<!-- /generated -->

#### MSF-IR11 · The owner shares a Data Endpoint to named people; only an operator shares one to its Universe
- **When**: `UpdateDataEndpoint` is given `share`
- **Evaluation**: first matching row, top to bottom

| # | Condition | share |
|---|---|---|
| 1 | the caller does not own the endpoint | no; MSF-IR2 decides the response |
| 2 | `share` is UNIVERSE **and** the caller holds neither the Universe Admin nor the System Admin role | no; fail the call |
| 3 | `share` is USERS **and** it names an account that does not stand in the endpoint's Universe | no; fail the call naming those accounts |
| 4 | `share` is PERSONAL, **or** USERS with an empty list | unshare |
| 5 | otherwise | yes, replacing the previous visibility and list whole |

- **Also**:
  - An endpoint is PERSONAL until its owner shares it; an endpoint made before sharing existed is PERSONAL.
  - Sharing widens calling and listing only (MSF-IR2). Updating, deleting and approving a write stay the owner's, and a
    Canvas draft or report embeds only its own author's endpoints (CR-C4, CR-I28).
  - When an account is deleted, its id leaves every USERS list, and an endpoint whose list becomes empty returns to
    PERSONAL. The endpoint itself goes with its owner's account (MSF-IR1), for everyone it was shared to.
  - `share` is set only through `UpdateDataEndpoint`; no screen sets it (UX-I1). Registration, update and list responses
    carry the visibility; the USERS list goes to the owner only.
- **See**: MSF-IR2 · MSF-IR9 · CR-I7 · CR-I22 · CR-I26
- **Why**: the widths and the operator's hand on the Universe width are the ones reports and Saved SQL already use, so
  "shared" means one thing on every saved artifact: a list in front of everyone in the Universe is opened by an operator,
  or it becomes the sum of personal notes (CR-I26). As with Saved SQL, an operator shares only their own, since an
  endpoint has no proxy-editing axis (CR-I22). Only the owner unshares: unlike Saved SQL, an endpoint leaves with its
  owner's account, so no shared entry outlives the person who could take it down. Embedding stays the author's own
  because report deletion and report writes assume the endpoints a document embeds are its owner's (CR-I28, CR-C41).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#share` · `McpDataEndpointStore#purgeForUserDeletion` · `McpDataEndpointStore#setShare` · `ReportCrudService#memberIds` · `UniverseShareGate#isSharer`
- **Tests**: `DataEndpointWriteIsApprovedOnceAndCalledUnaskedTest` · `McpDataEndpointServiceTest`
<!-- /generated -->

#### MSF-IR12 · ReadDataEndpoint reads a Data Endpoint that reads, and refuses one that changes data
- **When**: `tools/call` names `ReadDataEndpoint` with an `endpointId`
- **Evaluation**: first matching row, top to bottom

| # | Condition | call | fail the call |
|---|---|---|---|
| 1 | the caller's Tool Policy closes `CallDataEndpoint` | no | yes, as `CallDataEndpoint` is refused |
| 2 | the endpoint is not one the caller may call (MSF-IR2 row 3) | no | yes, the same response as a nonexistent one |
| 3 | the endpoint holds a write, pending or approved (MSF-IR10) | no | yes, saying it changes data and that `CallDataEndpoint` runs it; nothing ran |
| 4 | otherwise | yes, exactly as `CallDataEndpoint` calls an endpoint that reads (MSF-IR1) | no |

- **Also**:
  - It takes `CallDataEndpoint`'s arguments (`endpointId`, `limit`, `offset`, `params`, `snapshot`, `watched`) and answers in
    the same shape. A `snapshot` of `read`, `refresh` or `scheduled` is allowed: each reads, or keeps, the caller's own rows of
    that endpoint (MSF-IR1) and changes no data of the person's.
  - Its Tool Policy is `CallDataEndpoint`'s, for the data surface's own row (`quvi-data:CallDataEndpoint`) and the tool's alike, hiding
    included; MCP Gateway has no row for `ReadDataEndpoint`. Its Audit Log line and REPORT turn row are `CallDataEndpoint`'s
    (MSF-IR4), under its own name, and an endpoint of another owner shared to the caller names that owner (MSF-IR2 row 2).
  - It is marked a read (`readOnlyHint` true, MSF-DC4). `CallDataEndpoint` is not, because it also runs a write; its description
    sends a caller that reads to this tool.
- **See**: MSF-IR1 · MSF-IR2 · MSF-IR4 · MSF-IR10 · MSF-DC4 · QAP-I3
- **Why**: a client that asks its person before any tool not marked read (an App's host, an agent) cannot tell from the
  tool whether one call of `CallDataEndpoint` reads or writes, so it would ask for every row it reads; a tool that can only read
  carries the mark, so the question is kept for the call that can change data. The server of this surface is already
  consented to once per person (PID-I5), so a read adds nothing to ask. The refusal in row 3 is what makes the mark true:
  without it the tool would run a write unasked. Reusing `CallDataEndpoint`'s policy leaves no way around a person's closed
  `CallDataEndpoint` and no second row to keep in step.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointCatalog#policyToolOf` · `McpDataEndpointService#read` · `McpDataEndpointToolService#callTool` · `McpDataToolMetadata` · `McpGatewayService`
- **Tests**: `DataEndpointWriteIsApprovedOnceAndCalledUnaskedTest` · `McpDataEndpointCatalogTest` · `McpDataEndpointServiceTest` · `McpDataEndpointTraceTest` · `McpGatewayReadDataEndpointHasNoRowTest`
<!-- /generated -->

## 8b. Authorization server — the token a person consented to

**quvi-data is MCP's authorization server.** web_quvi's login (password, IdP) confirms the person; from there quvi-data turns consent into a
code, the code into a token, and verifies the token on MCP calls (ADR m8qx2c).

#### MSF-IA1 · Discovery is at the standard places
- **Applies to**: OAuth metadata
- **Rule**: for the door, protected resource metadata (`/.well-known/oauth-protected-resource/mcp/data`, and the same document at
  `.../mcp` for the alias, RFC 9728) names this
  deployment in `authorization_servers`; authorization server metadata (`/.well-known/oauth-authorization-server`, RFC 8414)
  carries the endpoints, `code_challenge_methods_supported: [S256]` and `authorization_response_iss_parameter_supported`. An MCP
  401's `WWW-Authenticate` points by `resource_metadata` to the door's document; `.../mcp/quvibot` has none (404). Every URL is built from `quvi.public-base-url`.
- **Why**: if the URLs differ from what is seen outside, the client cannot match the issuer.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthServer#authorizationServerMetadata` · `McpOAuthServer#challengeOf` · `McpOAuthServer#protectedResourceMetadata` · `McpOAuthServerController`
- **Tests**: `McpOAuthServerResourceMetadataTest` · `McpServerBoundaryTest` · `McpServerDataPlaneBoundaryTest` · `McpUserSurfaceIdentityTest`
<!-- /generated -->

#### MSF-IA2 · Clients register by Dynamic Client Registration; deployments that name trusted hosts also accept Client ID Metadata Documents
- **Applies to**: client registration; the one exception is MSF-IA8's front proxy client, pre-registered by configuration
- **Rule**:
  - DCR stores no client id; the id is the signed registration content (name, redirect_uri).
  - CIMD is off while `quvi.oauth.cimd.trusted-hosts` is empty. The authorization server must reach out to the client's HTTPS URL,
    so deployments with no egress leave it off (DCR alone works). When on, only documents on those hosts are read: the client_id is
    an `https://` URL with a path, the document must state that URL as `client_id`, and it becomes a client only when it is a public
    client's document (`client_secret*` and any auth method other than `none` refused) **and** its `redirect_uris` match. Documents
    are cached briefly, redirects are not followed, and metadata advertises `client_id_metadata_document_supported` only when supported.
  - A loopback redirect_uri matches whatever its port (RFC 8252). (ADR r7h2vc)
- **Why**: registration must work without a stored client table and without egress.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpClientMetadataDocuments` · `McpOAuthServer#redirectMatches` · `McpOAuthServer#register`
- **Tests**: `McpClientMetadataDocumentsTest` · `McpOAuthServerClientMetadataTest` · `McpOAuthServerTest`
<!-- /generated -->

#### MSF-IA3 · Consent happens only on a screen where the person is logged in
- **Applies to**: `/oauth/authorize`, a web_quvi screen
- **Rule**: not logged in, the person goes to the login screen and comes back. A wrong client or redirect_uri is written on the
  screen, never redirected to. The quvi-data endpoint that issues the code opens only by API key auth (web_quvi).
- **Why**: a person is never sent to an address whose sender is unknown. Opened by session, the browser of whoever opens a link
  someone else made would receive a code without consent.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthServer#validateAuthorize` · `McpOAuthServerController#authorizeDecision` · `quvi-data/src/main/java/com/daquv/quvi/config/security/SecurityConfig.java`
- **Tests**: `McpOAuthServerClientMetadataTest`
<!-- /generated -->

#### MSF-IA4 · The token carries the consent-time permission attributes inside its signature
- **Applies to**: QUVI-issued access tokens
- **Rule**: MCP calls skip the person's login, so the token brings the values access rules read, and each call swaps them in.
  Attribute headers sent by the client are discarded. After consent, IdP-side attribute changes take effect only at the next consent.
  On the one door they reach the tools through the agent state, **on every call and from that call's token alone**: a
  tool that judges under them (`SubmitEvalAnswer`, `ExecuteSql`) sees the same values the console would, and a call that brings none
  runs with none, never with an earlier call's.
- **Why**: trusting client headers would let the client pick its own access rules.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy#authenticate` · `McpOAuthServer#issueCode` · `McpOAuthServer#verifyAccess` · `McpServerToolService#callTool`
- **Tests**: `McpBotCallCarriesRequestAttributesTest` · `McpOAuthServerTest`
<!-- /generated -->

#### MSF-IA5 · The provider boundary is measured per deployment
- **Applies to**: issuing codes and tokens and accepting access tokens
- **Rule**: the supplier boundary here is the deployment's license (`deployment.md` DEP-D23): while it is in force the
  deployment issues codes and tokens and accepts access tokens, and when it is not, the gate in front of every entrance
  refuses them all. No API Key is counted.
- **Why**: a standard MCP client puts one token in `Authorization`, so a key cannot be checked per request (AR-I3). The API
  Key that once stood in for it was stored as a hash and could only be counted, so a row a DBA wrote opened the door; the
  license is checked by its signature, and it also binds a customer who bought only the data MCP (ADR q4l7nv).

<!-- generated: spec-links — do not edit -->
- **Code**: `LicenseGateFilter` · `McpExternalIssuer#verify` · `McpOAuthServer#firstPartyAccess` · `McpOAuthServer#token` · `McpOAuthServer#verifyAccess`
- **Tests**: none
<!-- /generated -->

#### MSF-IA6 · The grant (person × client) is what refresh rests on
- **Applies to**: QUVI-issued codes and tokens
- **Rule**: authorization code 60 s, single use; access 1 hour; refresh 30 days, rotated on every use. A refresh that was already
  used arriving again means one of the two was stolen, and the grant is revoked; of the same refresh arriving at several instances at
  once, exactly one is rotated. A grant is a row of its own table holding the one valid refresh id, and is deleted with the
  person. **A grant made before the person's password was last reset or changed no longer stands** — whoever held the old
  password may have approved a client, and the client must be approved again. quring changes the password (AR-I30), so this is
  judged from the account row at each use, not told. Access verification reads the grant every 30 s, so revocation takes up to
  that long to reach access tokens.
- **Why**: rotation turns a stolen refresh into a detectable event; a password change that left the grants alive would cut
  nothing off for a stolen account.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthGrantStore#findCached` · `McpOAuthGrantStore#rotate` · `McpOAuthServer#exchangeCode` · `McpOAuthServer#refresh` · `McpOAuthServer#verifyAccess`
- **Tests**: `McpOAuthGrantCacheWindowTest` · `McpOAuthRefreshAcrossInstancesTest` · `McpOAuthServerTest`
<!-- /generated -->

#### MSF-IA8 · A front proxy's URL can be a second resource, and tokens for that audience never open quvi-data surfaces
- **Applies to**: `quvi.oauth.front-resource.*`
- **Rule**: on only when the proxy's URL, name, client id and the SHA-256 of its secret are all given; partial or malformed settings
  turn it off with a warning, and a URL equal to quvi-data's own never turns it on. Tokens issued for that URL fail the per-surface check of
  token verification. The proxy's client is pre-registered by configuration (one redirect_uri, `<URL>/connect/identify`), may request
  only its own resource, and must show its secret at the token endpoint. The consent screen shows its name, saying to whom the token
  is given.
- **Why**: a front proxy's token becoming a key to quvi-data would break the token-passthrough ban by the back door. quvi-data does not know
  what the proxy is; URL, client and secret are all there is (ADR q7m3xk).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthFrontResource` · `McpOAuthServer#acceptsResource` · `McpOAuthServer#authenticateClient` · `McpOAuthServer#requireFrontSecret` · `McpOAuthServer#validateAuthorize`
- **Tests**: `McpOAuthFrontResourceTest`
<!-- /generated -->

#### MSF-IA9 · The front proxy knows the person only through `POST /oauth/introspect` (RFC 7662)
- **Applies to**: introspection
- **Rule**: client authentication is required and only the front proxy's client passes. Only an access token whose audience is the
  proxy's own resource is `active: true` (`sub`, `iss`, `aud`, `exp`); a token for another audience, a QUVI-surface token, a token
  whose grant is revoked or whose person is deleted is `active: false`. Permission attributes are never included. A deployment that
  has not turned it on authenticates nobody here and does not advertise it in metadata.
- **Why**: the endpoint must not become a window for identifying people from others' tokens.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthServer#authorizationServerMetadata` · `McpOAuthServer#introspect` · `McpOAuthServerController#introspect`
- **Tests**: `McpOAuthFrontResourceTest`
<!-- /generated -->

#### MSF-IA10 · Access tokens (JWT) from a trusted external issuer can be accepted
- **Applies to**: `quvi.oauth.trusted-issuer.*`; off while empty, with behavior unchanged
- **Rule**:
  - On, quvi-data is that issuer's resource server: only access tokens whose signature, `iss`, `aud`, `exp` and `iat` hold
    (ID and refresh tokens refused). **The signature algorithm is one the deployment allows (`algorithms`: `RS256`, `ES256`,
    `EdDSA`; default `RS256`) and the one the signing key's type decides** — the header `alg` must name that key's algorithm, so
    the header never picks one. An unknown name in `algorithms` keeps the external issuer off. **The audience is each surface's own URL**, so a token for `/mcp/data` opens no other surface.
  - **The operator tools are carried for them too; which of them the person gets is set by the person's role, not the token.**
    The role is the one stored for the person; the token gives none and changes none (AR-I30). Each call's token attributes
    decide the Universe through scoped Assignment Conditions.
  - The person is one token claim (`user-claim`, default `email`, needing `email_verified=true`). **MSF-ID3 holds here too**: a
    person quvi-data does not have is refused and never created (AR-I30). Permission attributes
    are read **from token claims on every call**: all claims except protocol claims, with no setting to choose them. Which claim
    serves permissions is decided by the names the operator writes in rules; keeping users from editing that claim is the issuer's
    job. MSF-IA4's consent-time freeze does not apply.
  - **The same token also opens the result file links (`/files/rows|workspace|notified/{token}`, AR-C15)**, judged as the data
    surface: the audience is `/mcp/data`'s address. quvi-data's own tokens (`qvo.`) do not open them. This is how a deployment
    with no web_quvi opens a link as the signed-in person, with no API key.
  - Coexists with quvi-data's own tokens (`qvo.`). Protected resource metadata advertises only the external issuer, with the scope to
    request in `scopes_supported` (the door's `serverName`, `quvi-data`; the realm's client scope of the same name carries the door's URL as
    audience). Keys are read over egress transport and cached; once they cannot be read and the cache expires, tokens are refused.
  - **The door answers any request without identity, whatever the method (including `ping` and
    `notifications/initialized`), with 401 and `WWW-Authenticate`**, from which the client finds the authorization server.
- **Why**: identity, attributes and lifetime return to the customer IdP, and the customer's task becomes one OIDC issuer (ADR h8c4rz, m2v6qd, a50gad).
  The algorithm list lets a deployment follow its issuer off an algorithm it no longer trusts without a release (ADR rfgnfe).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpExternalIssuer` · `McpOAuthAuthenticationStrategy#authenticate` · `McpOAuthServerController#surfaceMetadata` · `McpServerController#handle` · `McpServerController#openStream`
- **Tests**: `McpDataSurfaceForATrustedIssuerBootTest` · `McpExternalIssuerTest` · `McpOAuthExternalTokenAuthenticationTest` · `McpServerExternalTokenInitializeTest` · `McpUserSurfaceIdentityTest`
<!-- /generated -->

#### MSF-IA7 · The signing key derives from the at-rest key
- **Applies to**: the token signing key
- **Rule**: a deployment with the at-rest key derives it from that key and stores none. A deployment without one draws it at
  first use and keeps it in the deployment secret table; when instances draw at once, the first key stored wins and every
  instance uses it. A key found in text_store, where it used to be kept, is moved to the table when it is read and the
  text_store copy is erased. Once the at-rest key is set, the stored key is deleted — only after the recovery code keys
  derived from it are kept sealed.
  - The signing key therefore changes when the at-rest key is first set, and nothing signed under the old one opens
    afterwards: access and refresh tokens, client registrations, and the seven-day result-file and notification-response
    links. Only the recovery code keys are carried over.
- **See**: DEP-D24
- **Why**: a key changing at each restart would make everyone using an MCP client log in again after every deployment. A
  plaintext key left in the DB after the at-rest key is set signs nothing and leaks with a DB dump. It is not kept to open
  the old tokens either: a client registration never expires, so the key would never become deletable.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthSigningKey`
- **Tests**: none
<!-- /generated -->

## 8c. Screen code — the agent writes it, quvi-data inserts the data

#### MSF-IO8 · The agent writes screen code itself, and WriteFile inserts the data
- **Applies to**: `WriteFile` given `endpoints` on an `.html` the agent wrote with `Bash`
- **Rule**:
  - For each endpointId given in `endpoints`, rerun that SQL as this person now and insert the masked rows at the head of the
    document as `window.quvi.endpoints`. The file stays in the workspace's `outputs/` and is attached under the answer for
    download when the turn ends. Rows never pass through the model. The inserted values are a snapshot of the moment of writing;
    the file never refreshes itself — only a screen opened with `OpenInCanvas` and saved as a report refreshes
    (ADR [f8yi9c](../adr/f8yi9c-canvas-draft-binds-its-data-endpoints-as-report-datasets.md)).
  - A file always holds one inserted script; rewriting the whole page with `Bash` drops it, and the endpoints are given again. The pre-rename argument
    `queries` and the screen-code names `window.quvi.queries` and `query()` are still read for a while, so ongoing conversations and
    old screens do not silently lose their data. quring's `WriteFile` reads only the screen-code names: it refuses the argument
    `queries` and names `endpoints` (AGH-I42).
  - Data is added without rewriting the document: a call reruns only the endpoints it is given and puts them into the inserted
    data — one already there takes the new rows in its place, a new one goes after the ones already there, and an endpoint not
    given keeps its rows. The order is what `OpenInCanvas` numbers datasets by, so a report's existing datasets keep their numbers.
  - If any endpoint fails to run, the file is left unchanged. No external URLs (CDN, fetch): the document must be self-contained.
  - In a conversation with no Data Endpoint (the console conversation and the like), `WriteFile` refuses `endpoints`.
- **Why**: data reaches the document without the model handling rows (MSF-IR7).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#snapshotOf` · `WorkspaceHtmlData#embed` · `WorkspaceHtmlData#merge` · `WriteFileHandler`
- **Tests**: `WriteFileHtmlDataTest`
<!-- /generated -->

## 8d. Custom context — instructions and the Skills extension

#### MSF-IC1 · A surface offers the Semantic Context, and nothing else of the custom context, at MCP's standard places
- **Applies to**: custom memory and custom skills on each surface
- **Rule**: what a surface serves of the custom context is the Semantic Context (ACC-I24): the Universe-owned memory and
  skills that load into the query agent's SQL_AGENT, at the connection's Version: the Branch its URL names (MSF-ID16), on
  ONE the live Branch it is pinned to, as the data tools read it (MSF-OD4), and main otherwise. Skills follow a pin that
  moves at the next request; `instructions` are sent once, so their memory follows at the next `initialize` or
  `server/discover`. Memory goes at the end of
  `initialize`'s `instructions`, whole — the surface sets no length cap of its own and cuts nothing; skills go as
  resources `skill://<name>/SKILL.md` of the Skills extension (SEP-2640), through `skills/list`, `skills/get`,
  `resources/list` and `resources/read`. Nothing a person owns is served — a person's own memory and skills belong to
  that person's agent — and neither is any item that did not select SQL_AGENT.
- **Why**: the Semantic Context is what describes the data the tools read, so an outside agent answers from it as
  quvi-data's own agent does; custom context beyond it is held by the agent that asks. Size is bounded
  where it is registered (ACC-I10); a second, smaller cap here would cut a memory registered within its cap, silently and
  only for outside clients.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#instructionsOf` · `McpCustomContext#resolve` · `McpServerController#initialize` · `McpServerController#skills` · `McpSkillsResponder#respond`
- **Tests**: `McpCustomContextIsSemanticContextOnlyTest` · `McpCustomContextWholeMemoryTest` · `McpOneDoorServesThePinnedBranchsContextTest` · `McpServesTheSameContextWhateverPeopleOwnTest` · `McpSkillsResponderTest` · `McpSkillsWireFixtureTest`
<!-- /generated -->

#### MSF-IC2 · No workaround tools
- **Applies to**: clients that cannot yet read the extension
- **Rule**: they do not see skills; catching up is the client's job.
- **Why**: a workaround tool would become an external contract (MSF-I6) for a gap that closes by itself.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#catalog` · `McpServerController#sessionScoped` · `McpServerToolService#offers`
- **Tests**: none
<!-- /generated -->

#### MSF-IC3 · Skill names follow the Agent Skills rules
- **Applies to**: the `<name>` in skill URIs
- **Rule**: titles people write (Hangul, spaces) cannot go in a URI, so they become lowercase ASCII letters, digits and `-`; when
  nothing remains, the name is a hash of the title. The original title stays at the head of the body.
- **Why**: the URI must be valid and stable while the person's wording is kept.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#skillFiles` · `McpCustomContext#slug`
- **Tests**: `McpSkillNameTest`
<!-- /generated -->

#### MSF-IC4 · `instructions` name the account the connection acts as
- **Applies to**: `instructions` on every surface, in `initialize` and in `server/discover`
- **Rule**: after what the surface does and before the memory (MSF-IC1), one line names the account id, its roles (a
  Semantic Layer level as the one level held, not the levels below it) and its Universe by name and id, and asks the
  agent to tell the person before changing anything when that is not the account or Universe they meant. No role and no
  Universe are written as such. Values that change during a connection stay out: the Branch is carried by the `branch`
  prompt and by every write's result. A Branch-reading connection's Branch is fixed by its address, so a line after the account
  line names it (MSF-ID16). Secrets never appear. For a System Admin a second line names this deployment's
  license: deployment name, last day, note and id; from 30 days before the last day it adds the days left, that every API
  and MCP call is refused from the next day while the data stays, and to ask Daquv for a new license and put it in
  `QUVI_LICENSE` before then (`deployment.md` DEP-D23). A development build serving without one says so. Other roles do
  not get it.
- **See**: MSF-I12 · MSF-T7
- **Why**: the agent acts with that account's rights on a shared server, and MCP has no standard place that names the
  user. Without this line a wrong account is found only after its edits are recorded under it, and the agent can only
  guess from what it reads. The license line is the System Admin's because replacing the license is theirs, and a
  customer that bought only the data MCP has no quring notification to tell them.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#identityOf` · `McpCustomContext#instructionsOf` · `McpCustomContext#licenseLine` · `McpServerController#discover` · `McpServerController#initialize`
- **Tests**: `McpInstructionsNameTheAccountTest`
<!-- /generated -->

#### MSF-IC5 · The data surface also serves its product skills, data side only, in English
- **Applies to**: `skills/list`, `skills/get`, `resources/list`, `resources/read` on DATA and on the one door
- **Rule**: before the Semantic Context skills (MSF-IC1), the surface serves the product skills marked for it (`Reports and
  Charts`, `Data Analysis and Forecasting`, `Analysis Functions`, `Federation Query`), in their English edition whatever the
  deployment's prompt language. A skill whose body drives agent-side tools a client of this surface does not have (the
  Canvas, writing files, a shell) is served in a data-side edition that names only this surface's tools — for `Reports and
  Charts`: aggregate with `ExecuteSql`, register a Data Endpoint, read its rows with `ReadDataEndpoint`; drawing is the
  client's own.
- **Why**: an outside agent gets the same procedures for these tools as QUVI's own agent, from the server that owns the
  tools — not from a copy kept in each agent. The tool descriptions it reads are English, so the procedures are too.
  Naming tools the client does not have would send it calling them.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#resolve` · `ProductSkills#forDataSurface` · `quvi-data/src/main/resources/seed/skills.yaml` · `quvi-data/src/main/resources/seed/skills/en/report_chart_data.md`
- **Tests**: `McpDataSurfaceGenericClientTest` · `McpServesTheSameContextWhateverPeopleOwnTest`
<!-- /generated -->

## 8e. Operator tools plugin bundle

#### MSF-IP1 · A deployment serves the bundle of its own version
- **Applies to**: `/plugins/marketplace.json` (Claude Code marketplace) and the `/plugins/quvibot-<version>.zip` it points to
  (archive plus sha256)
- **Rule**: the bundle holds the operator tools' product skills and the connection to this deployment's `/mcp/data`, named `data`. It opens without auth,
  since it is only product usage and addresses.
- **Why**: customers who cannot reach GitHub or the internet reach it wherever MCP reaches, and tool names and skills are always the
  same version.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviBotPluginController#archive` · `QuviBotPluginController#marketplace` · `quvi-data/src/main/java/com/daquv/quvi/config/security/SecurityConfig.java`
- **Tests**: `QuviBotPluginArchiveTest`
<!-- /generated -->

#### MSF-IP2 · The same content yields the same bytes
- **Applies to**: the plugin zip
- **Rule**: zip entry timestamps are fixed and their order is set. Claude Code takes this URL over HTTPS only.
- **Why**: Claude Code refuses to install when the sha256 in marketplace.json differs from the downloaded zip.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviBotPluginController#archive` · `QuviBotPluginController#put`
- **Tests**: `QuviBotPluginArchiveTest`
<!-- /generated -->

## 8c. Notification tool (part of `/mcp/data`)

**A notification is quvi-data's own outbound message: the caller's subject and text with one table of the caller's own stored answer as
evidence, sent to a named recipient of the caller's Universe.** The tool stands on the data surface (§8) so that every
orchestrator reaches it the same way. Whether each recipient may receive it is decided by the server, not by
the calling model: the guardrails, the recipients and their SQL conditions are per-Universe Notification settings
(`notification.md`), and the same gate judges an operator's subscription that sends a matched data condition to a Webhook.

#### MSF-IN1 · A notification goes only to named recipients of the caller's Universe, with the caller's own non-empty table as evidence
- **Applies to**: `SendNotification`
- **Rule**:
  - the recipients are names only. The input schema offers the names of the caller's Universe as an `enum` and has no field that
    takes an address; a name that is not a recipient of that Universe is an error and nothing is sent to anyone. A person whose
    Universe has no recipients does not see the tool.
  - the evidence is a successful data SQL of a stored answer of the caller's own (`workflowId` with `index`), judged as for a
    Data Endpoint (MSF-IR3, row 2); another person's answer is refused. A table with no rows is refused: the rows are the
    evidence. It is still handed to each named recipient's guardrails, which refuse it as no evidence and keep it in Recent
    notifications. Its values are the stored rows as the caller reads them, cut at the Universe's evidence row limit and saying so.
  - the mail carries the caller's `subject` and `message` as written, with the evidence table, except that each value the evidence answer
    masked is replaced as the table shows it, under the caller's masking judgment (`notification.md` I9). When which values that
    answer masked cannot be told, the call is an error and nothing is sent to anyone.
  - one file the caller made may go with it, as a name and a base64 `content` field, so an agent's host puts the bytes there
    from its own workspace (SBX-I16). The schema offers the field only when a recipient of that Universe takes files, only
    those recipients get its link (`notification.md` §4), and a record of the call keeps the file's name, not its bytes.
  - each named recipient is judged and sent separately (`notification.md` I4–I7); the result lists `sent`, `held` or `refused` per
    recipient.
- **Why**: a model misled by text inside the data must not be able to pick an address. Choosing who may receive is the operator's,
  per Universe, so a request like "notify Finance" maps to a recipient the operator named. What may go out is decided by the
  recipient's guardrails, not by a fixed rule on the content. The model writes the text from the answer it saw, so without the
  replacement a value the table masks would reach the recipient through the subject or message.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpNotificationCatalog` · `McpNotificationToolService` · `NotificationDownloadLinks`
- **Tests**: `McpNotificationToolServiceTest`
<!-- /generated -->

#### MSF-IN2 · A held notification is not an error, is counted per recipient, and the next one to that recipient reports the count
- **Applies to**: `SendNotification`
- **Rule**: a recipient whose SQL condition does not hold, cannot be checked or awaits its first approval, the same SQL with the same
  rows sent to the same recipient again within the Universe's duplicate window, and a recipient past its daily cap in a KST day are
  all held: the call answers `status: held` with the reason, not an error, and the caller must not retry. Held calls are counted per
  recipient by reason, and the next notification sent to that recipient carries those counts as its first table, then resets them.
  The counts and the daily cap are kept in one ledger per Universe that every instance reads and writes under one database lock.
- **Why**: a scheduled orchestrator asks the same question again and again; without holding, the same anomaly would arrive every
  run, and without the count a person would not know what was held back. A lock inside one JVM would let each instance send the
  same notification once (ADR 0033).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpNotificationToolService` · `NamedLock` · `NotificationGate#send` · `NotificationLedger#admit`
- **Tests**: `McpNotificationToolServiceTest` · `NotificationDailyCapAcrossInstancesTest`
<!-- /generated -->

## 8f. Screen tools (part of `/mcp/data`)

**Tools a screen calls as the person looking at it, and that a host does not offer its model.** A feature that quvi's own
screen reaches through REST has no tool a model could call, because it is for a person's hands (the statement the editor
would send, the saved SQL, the release request). A screen that has no other door to quvi-data, such as quring's, reaches
it through the data surface instead, by a tool of this kind, so that the person, their permissions and the Audit Log are the
same as for every other data call. The surface stays one generic MCP server: it does not ask which client is calling.

#### MSF-SC1 · Screen tools are alike for every client, marked app-only
- **When**: `tools/list` or `tools/call` on DATA
- **Rule**: expose the screen tools this person's Tool Policy lets through (MSF-ID8) and whose screen stands for them
  (MSF-SC8), after the other tools, and mark each app-only: `_meta.ui.visibility` is `["app"]` — except the tools of
  MSF-SC12 and MSF-SC22, which the person has an agent use, marked `["model", "app"]`. MCP Gateway has a
  `quvi-data:<tool>` row for each — a read, or a write for one that writes (MSF-SC6) — so an operator can open or hide
  it there.
- **Also**:
  - The list and the call do not depend on which client asks or which issuer signed its token: every client gets the same
    list for the same person.
  - A tool a screen calls carries a **role** in `_meta["com.daquv.quvi/role"]` — a lower-case name (`sql.execute`, `saved-sql.save`) that no tool name takes. A screen names the tool it calls by its role, never by its name, so the server may rename a tool and every screen still finds it; a host that relays the call resolves the role against the same list.
  - App-only tells a host that relays the list to a model to leave the tool out of the model's list and not to run it for
    the model. quring-agent is such a host and does so: a name not on the model's list never
    reaches the data surface. A host that ignores it lets a model call what the person could do anyway: the call is the
    person's, with their permissions, and a write asks the person (MSF-C8).
- **Why**: a surface that answered one client differently from another would stop being one MCP server; who may see a tool is the person's permission, and who shows it to a model is
  the host's convention.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataToolRouter#listTools` · `McpGatewayService` · `McpScreenToolCatalog` · `McpScreenToolService` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java`
- **Tests**: `McpGatewayScreenToolRowTest` · `McpMyRecordToolsGateTest` · `McpScreenToolsGateTest` · `McpScreenToolsStandWithTheMcpServerTest` · `McpToolRolesTest`
<!-- /generated -->

#### MSF-SC13 · A screen the surface carries for a tool is one of the surface's resources
- **Applies to**: `resources/list` and `resources/read` on DATA, and a tool definition's `_meta.ui.resourceUri`
- **Rule**:
  - A tool's screen is served as an MCP Apps resource (`text/html;profile=mcp-app`, no outside resources) that the tool's definition names. A client that draws it draws the tool's result; a client that does not still has the result's text and `structuredContent`.
  - The screen belongs to the MCP surface, not to quvi-data as a product with a screen of its own: every client gets the same screen for the same person, and it reaches quvi-data only by calling tools on this same list as the person (MSF-SC2). A host decides what to draw by the shape of a result and the marks the list carries, never by a tool's name.
  - A tool is given a screen only where seeing is better than being told: data looked at by eye — a table preview, the statement an editor sends beside its result table, a file to take. A list or a form that the agent does with the same tool is not given one.
  - A host reads the resource only at an address a tool of the same server's list names, with the person's own token, and keeps it nowhere. quring loads the page into its frame from an address that opens once, never from `srcdoc`, for the reason CW-I26 gives; whoever is in the conversation may have it drawn.
  - In a conversation, a finished call of a tool that names a screen is drawn by that screen under the call. The conversation keeps the screen's address and the call's own arguments, never the result: the screen calls the tool again as whoever looks, so each person sees what their own permissions give.
- **See**: MSF-SC1 · MSF-SC2 · MSF-SC14 · MSF-DC4
- **Why**: quvi-data serves every channel, so a screen it ships must be one any MCP Apps host can draw, not a part of one product's console that needs the tool's name to find it. Keeping to what is better seen keeps the agent's tools the one way to do everything else (MSF-SC1).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpReportTools` · `McpScreenToolCatalog#forModel` · `ReportExportImportService#exportReport`
- **Tests**: `McpUiResourcesTest`
<!-- /generated -->

#### MSF-SC14 · A host draws a tool's screen where it has no network and no identity, and the screen reaches only what the person may call
- **Applies to**: a host of quring that draws a tool's screen (MSF-SC13)
- **Rule**:
  - The screen is drawn in a frame with no origin of its own, allowed to run scripts and nothing more, under a policy that gives it no network and no outside resource. The policy is set ahead of the screen's own text.
  - The screen and the host speak over MCP Apps' messages only, and only the host's own frame is answered. The screen never holds the person's token or confirmation.
  - A call the screen makes is the person's own call (MSF-SC2): the host passes it on whole, and a tool the server did not mark for a screen is refused there, not by the host's knowledge of the tool. A write asks the person in the host's own dialog before it runs (MSF-SC6); the screen hears only that it was approved or denied.
  - What a screen may ask of the host beyond reading its result and calling tools — opening a link, sending a message, saving a file — is not given.
- **See**: MSF-SC1 · MSF-SC2 · MSF-SC6 · MSF-SC13
- **Why**: a tool's screen is a page the server's author wrote, and the person looking at it holds more rights than the page should. With no network and no identity, the only thing the page can do with what it is shown is draw it, and the only thing it can do to the person's data is what the person's own call path would let the person do.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSF-SC2 · A screen tool is called through the same doors as any data tool
- **Applies to**: `tools/call` of a screen tool
- **Rule**:
  - The person is the token's person, nothing else. A screen tool's arguments name no person, permission or data source
    (MSF-ID2), and an argument it does not declare is refused before it runs.
  - The call passes Guardrail, then the person's Tool Policy under `quvi-data:<tool>` with the tool's own name as the
    fallback (MSF-ID8, MSF-ID13), then runs. The Access Rules, Masking and Universe that apply are the person's own
    (MSF-ID4). A tool the person's policy hides or blocks is left out of the list and refused on a call.
  - Every call writes one Audit Log line `tool.<name>` with the person as actor: run, refused by Tool Policy, or refused by the
    tool. A failure nobody expected is written by the outer fence of `tools/call` (MSF-T3).
  - A screen tool that writes asks the person before it writes, by elicitation, as every data write does (MSF-C8,
    MSF-SC6). The screen's click is not that confirmation: the host shows the elicitation to the person and returns their
    answer.
- **Why**: a second path to the same data, with its own idea of who is asking, is how a permission gets bypassed. One more
  tool is one more entry in a list and one service; the doors stay shared.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataToolRouter#call` · `McpScreenToolService#callTool`
- **Tests**: `McpDataPlaneSchemaPropertyTest` · `McpMyRecordToolsGateTest` · `McpScreenToolServiceTest` · `McpScreenToolsGateTest`
<!-- /generated -->

#### MSF-SC3 · `ShapedSql` shows the statement the SQL editor would send, with the person's own Access Rules applied
- **Applies to**: the screen tool `ShapedSql`
- **Rule**:
  - The one argument is `sql`, the editor's statement before shaping. The result is the editor's view of CW-C16: the
    statement with this person's Access Rules applied, whether any rule entered it, the rules that did (table, Semantic Table,
    type, the operator's description) and the placeholders left unfilled. It never runs the statement.
  - It answers what the SQL editor's own request answers for the same person and statement, including the refusals: the
    two are one computation. The data source is the one the person's scope designates, as for the editor; the tool offers no
    way to pick another.
  - The result is built anew on each call, kept nowhere, and holds only the caller's own rules (AS-I9).
  - Whether the screen shows the editor at all is the SQL floor's call (CW-I13), which does not close this tool (CW-A4):
    the floor decides what the screen shows, the person's access decides what they may get.
- **See**: CW-C16 · AS-I11
- **Why**: a person who takes the visible statement to a DB tool must get the rows the answer showed (CW-C16); on the
  quring screen that statement comes through the data surface because no other door of quring reaches quvi-data's REST.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#shapedSql` · `McpShapedSqlTool`
- **Tests**: `McpScreenToolsGateTest`
<!-- /generated -->

#### MSF-SC24 · `ShapedColumns` tells the SQL editor which columns a table under the person's Access Rules would return
- **Applies to**: the screen tool `ShapedColumns`
- **Rule**:
  - The one argument is `tables`, up to 20 Semantic Layer names as `ListTables` shows them. Each is taken to its DB Source
    and database name as `TablePreview` does (MSF-SC5). For each table the result says whether the person's Access Rules
    apply and, when they do, the database names in the header of a zero-row query run as the person. It returns no rows.
  - A table refused as a whole and one whose header cannot be fetched have an empty list; a table that cannot be resolved is
    left out. Neither loses the other tables' columns. A table no rule applies to is not queried.
  - The SQL editor of the quring screen takes its column candidates for a table under Access Rules from this answer only
    (AS-A15). Where the call itself fails it offers no column.
- **See**: AS-A15 · AS-I17 · MSF-SC2 · MSF-SC5
- **Why**: `GetTableSchema` hides columns only where quvi-data knows the whole visible list (AS-I17), so an alias, an
  expression or an unfilled placeholder in a column rule leaves the hidden names in its answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#shapedColumnNames` · `McpScreenTables` · `McpShapedColumnsTool`
- **Tests**: `McpShapedColumnsToolTest`
<!-- /generated -->

#### MSF-SC5 · `TablePreview` reads a page of a table as the person, sorted and filtered as the preview asks
- **Applies to**: the screen tool `TablePreview`
- **Rule**:
  - The arguments are `table`, and optionally `limit`, `offset`, a `sort` (one column and a direction) and `filters` (per
    column: the picked values, compared as text, and whether NULL rows stay). `table` is the table's Semantic Layer name,
    as `ListTables` shows it to the person. The Semantic Table of that name in the person's Universe main says the DB Source
    and the database name, the way ExecuteSql takes a statement's DB Source from the Semantic Tables it names (no argument
    names a source, a schema or a database name, MSF-SC2). A name not in that Semantic Layer — a database name included — is
    refused before anything runs, and the DB Source must still be one of the person's Universe. A column is read as its
    Semantic Layer name's database name, or the name the page's `columns` show. The result is one page of the table preview: the columns with their catalog details, the rows, whether more
    follow (`truncated`), the access notices and the rules that entered the statement.
  - It answers what the table preview's own request answers for the same person, the resolved DB Source and table and
    the same page, sort and filters, including the refusals: the two are one computation. The picked values reach the
    statement the way the preview's own request puts them there, bound or written by the source dialect's rules; the screen
    and the host never write them into SQL. The rows are read within this person's Access Rules and Masking (DM-O9).
  - The result is built anew on each call and kept nowhere.
  - The person's agent may call it too, to show a table. What the agent reads is the page's columns and row count, never a row; the rows go to the table's screen (MSF-SC13) in the result's structured part.
- **See**: DM-O9 · MSF-SC2 · MSF-SC13
- **Why**: the preview's sort and filter are a statement only quvi-data can write for every dialect. A host that wrote the WHERE
  itself would need the source's type and quoting rules, which it does not have, and a filter that runs on one database and
  fails or misses on another is not the preview the person uses on quvi's own screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#preview` · `McpScreenTables` · `McpTablePreviewTool`
- **Tests**: `McpScreenToolsGateTest` · `McpScreenToolsRouteBySemanticTableTest`
<!-- /generated -->

#### MSF-SC6 · A screen tool that writes asks the person on its call and writes only on their approving answer
- **When**: `tools/call` of a screen tool that writes
- **Evaluation**: first matching row, top to bottom

| # | Condition | ask the person | write |
|---|---|---|---|
| 1 | the request cannot ask by form elicitation (MSF-C8 row 1) | no: refused, with the line that nothing was written | no |
| 2 | the tool would refuse it for this person (an item that is not theirs or not there) | no: that refusal | no |
| 3 | the call carries no `requestState` | yes: one form elicitation — the tool's question, approve or decline, a free-text reason | no |
| 4 | the answer fails as MSF-C8 rows 3 and 3a do, **or** the person's Tool Policy closed the tool since | no: fail the call | no |
| 5 | the person did not accept, **or** picked decline | no | no: the result says nothing was written |
| 6 | otherwise | no | yes: the tool runs once, as the person who answered |

- **Also**:
  - The question names what is written — the item's name, the new name, the folder — in the language of the person who
    is asked; it never carries the SQL, so it reads the same where the screen hides SQL (CW-I13).
  - Each step is one Audit Log line `tool.<name>` with the person as actor and the stage first in its summary: `asked`,
    `approved`, or `declined` with how (a decline with its reason, a cancelled form). A refusal at rows 1, 2 and 4 is a
    refused line, so no line says a question was asked that nobody saw. A run the service refuses on the approving
    answer is a refused line and leaves the question answerable, as MSF-C8 does.
  - The host's screen shows the elicitation, not a confirmation of its own: the click that called the tool is not the
    approval (MSF-SC2).
- **Why**: the screen tools reach the same data as quvi's screen through a door any client can call; a write through it
  that a click alone could make would be the one write on the data surface nobody was asked about (MSF-C8). Asking on
  the call keeps that door one generic MCP tool: every client sees the same question and the same refusal where it
  cannot ask.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpPersonDecision#resume` · `McpScreenToolService#callTool` · `McpScreenToolService#runApproved`
- **Tests**: `McpMyVocWriteToolsTest` · `McpQuestionToolsTest` · `McpReleaseQuestionNamesTheRequestTest` · `McpScreenToolWriteDecisionTest`
<!-- /generated -->

#### MSF-SC7 · The Saved SQL screen tools are the Saved SQL screen's own requests
- **Applies to**: the screen tools `ListSavedSql`, `RunSavedSql` (reads) and `SaveSql`,
  `UpdateSavedSql`, `ShareSavedSql`, `UnshareSavedSql`, `DeleteSavedSql`, `CreateSavedSqlFolder`, `RenameSavedSqlFolder`,
  `DeleteSavedSqlFolder`, `MoveSavedSqlToFolder` (writes, MSF-SC6)
- **Rule**:
  - Each answers what quvi-data's own Saved SQL request answers for the same person, refusals included: the list (their own and
    the Universe's shared ones, shared first), saving, renaming and editing, sharing (an operator, their own: CR-I22),
    unsharing, deleting, and the person's own folders of that list (LF-A1). The list carries the folders,
    whether the person may share and whether their Universe uses Access Rules at all (no rule's content); it carries no
    execution coordinate.
  - No argument names a DB Source (MSF-SC2). A save is the save with none designated: the server derives the coordinate
    as it does for that request. `RunSavedSql` runs the stored statement on its stored coordinate as the SQL editor's run
    does (CR-I21): a coordinate no longer among the person's Universe's DB Sources, or an empty one where that Universe
    does not have exactly one, runs nothing and says which (for the first, with the coordinate it was saved on, as the
    screen names it). The coordinate is quvi-data's record of the Saved SQL, not the caller's choice.
  - The result is built anew on each call; what is written is what the screen request would write.
- **See**: CR-I21 · CR-I22 · LF-A1 · MSF-SC2 · MSF-SC6
- **Why**: quring screen keeps a person's Saved SQL as quvi's screen does, and it has no door to quvi-data but the data
  surface; one computation keeps the two screens from drifting into two Saved SQL lists with different rules.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpSavedSqlFolderTools` · `McpSavedSqlTools` · `SavedSqlService`
- **Tests**: `McpSavedSqlToolsTest`
<!-- /generated -->

#### MSF-SC8 · The person's own VOCs and Approval Requests are read by the screen as that person, and only read
- **Applies to**: the screen tools `ListMyVocs`, `GetMyVoc`, `ListMyReleaseRequests`, `GetMyReleaseRequest`,
  `ListDecidableReleaseRequests` (all reads)
- **Rule**:
  - Each answers what the chat part's own request for the same thing answers for the same person, refusals included,
    and carries the records that request returns with the same fields:
    - `ListMyVocs(page?, size?)`: `content` (the VOCs the person left, newest first, without their Conversation),
      `totalElements`, and `awaitingCount` (how many of them have an answer the person has not read, VOC-C6).
    - `GetMyVoc(id)`: one of the person's VOCs with its Conversation; another person's VOC is refused as the reporter's
      own request refuses it (VOC-I9). Reading it does not mark the answer as read.
    - `ListMyReleaseRequests(page?, size?)`: `content` (the Approval Requests the person made, newest first),
      `totalElements`, and `capability`: whether their Universe takes requests, whether they have made any, whether they
      decide others'.
    - `GetMyReleaseRequest(id)`: one Approval Request the person made; another person's is refused as one that does not
      exist.
    - `ListDecidableReleaseRequests(page?, size?)`: `content` (the requests the person may decide now under their own
      Universe's Approval Rule, never their own, judged on each call, AP-I4), `totalElements`, and `count` (those waiting
      for a decision). A person the rule does not name gets none.
  - `page` is 0-based; `size` is 1 to 50 and is 20 when absent. A value outside that, or an `id` that is not a positive
    integer, is refused, not folded into range.
  - A tool stands for a person only where the chat part is on and the person clears the floor of its customer-screen spot
    (CW-I13): the list of their own VOCs for the two VOC tools, the list of their own Approval Requests for the next two,
    the list of requests to decide for the last. Otherwise it is left out of their list and refused on a call, with one
    Audit Log line, as MSF-SC2.
  - None writes. Replying to a VOC, withdrawing it and marking its answer read are MSF-SC12's; withdrawing a request,
    approving, rejecting and revoking are the writes of MSF-SC10, each asked of the person first (MSF-SC6).
- **See**: AP-I4 · CW-I13 · MSF-SC2 · VOC-C6 · VOC-I9
- **Why**: a screen of another front that shows a person their own VOCs and requests is the chat part's screen moved; it
  must read the same records, with the same idea of whose they are. A spot the deployment's floor closes on quvi's
  screen is closed here too, or the floor would shut one door and leave the other open. The writes stay where a
  confirmation already guards them.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpMyRecordTools` · `McpScreenTool#openTo`
- **Tests**: `McpMyRecordToolsGateTest` · `McpMyReleaseRequestToolsAreTheCallersOwnTest`
<!-- /generated -->

#### MSF-SC9 · The export screen tools hand a file out as a resource the same person reads on the same surface
- **Applies to**: the screen tools `ExportQuery` (the rows of a SQL the editor ran) and `ExportAnswerItem` (every row of a stored answer item), and
  `resources/read` of the address they hand out
- **Rule**:
  - A call runs nothing. Its content is one MCP `resource_link` (address, file name, `text/csv` or the XLSX type), and the
    same with the success envelope as `structuredContent`. `format` is `csv` (the default) or `xlsx`. The arguments are
    what the screen's own export sends, by the names MSF-SC2 allows: `ExportQuery` takes `sql`, the statement as the
    editor ran it, and runs on the DB Source ExecuteSql takes it to (the Semantic Tables it reads, else the person's
    default); `ExportAnswerItem` takes the answer's `workflowId`
    and the item's `index`, and, where the Universe counts outputs as inquiries, `inquiryPurpose` (IP-I4), which the address
    keeps for the read. An item the person could not open (NR-C18) gets no address.
  - The address (`quvi-file://export/…`) carries what the call was given, signed for this person, this surface and a
    day; the server keeps nothing between the call and the read, so any instance reads it alike. It points at a file; it
    is not a permission.
  - The file is made when the address is read with `resources/read` on the data surface, and only for the person it was
    signed for, before it expires: another person's token, a forged or expired address and an unknown one get the same
    "resource not found" (`-32002`); which it was goes only to a refused Audit Log line `resource.read`. The read passes the person's Tool Policy
    for the tool again: a tool hidden or blocked since gives no file.
  - The read runs, as that person, the computation quvi-data's own download runs for the same request, refusals included:
    the editor's export (`/db-browse/export-query`, the statement run again) and
    the item's file (NR-C18: the asker gets their own rows, anyone else in the answer's
    Universe the statement run again under their own Access Rules and Masking), with the Inquiry Purpose output gate where
    that download has it (IP-I9). The rows stop at the export's row cap and a file cut there is named `_first<cap>`.
  - The file comes back as one `blob` (base64) with its MIME type and, in `_meta["com.daquv.quvi/fileName"]`, its
    name. A file over 20 MB is refused, never cut: a cut CSV or XLSX is a broken file that reads as a whole one.
  - Each call and each read is one Audit Log line `tool.<name>` with the person as actor; the read's summary starts with
    `stage=read`, names the format and, when it gave a file, its size.
  - The same address and read serve `ExportAuditLog`'s file (AU-C15), which is not a screen tool.
- **See**: NR-C18 · IP-I9 · MSF-SC2 · MSF-SC5 · CW-C7 · AU-C15
- **Why**: a file leaves quvi-data the way MCP hands files out: a tool names a resource and the client reads it from the same
  server with the same token, so the person, their permissions and the Audit Log are those of every other data call. A
  sign-in link would send the screen to a door quring does not have; a file passed beside the protocol would be
  the one data the surface hands out without a read anybody can audit.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#export` · `DbBrowseService#exportQuery` · `McpExportFiles` · `McpExportTools` · `McpScreenToolService#callTool` · `McpServerController#skills` · `Nl2sqlRowsFileService#fileAsViewer`
- **Tests**: `McpExportToolsTest`
<!-- /generated -->

#### MSF-SC10 · The Masking Release screen tools write the release request screen's own requests
- **Applies to**: the screen tools `GetReleaseForResult` (read) and `RequestRelease`, `CancelReleaseRequest`,
  `ApproveReleaseRequest`, `RejectReleaseRequest`, `RevokeReleaseRequest` (writes, MSF-SC6)
- **Rule**:
  - Each answers what quvi's own release request surface answers for the same person, refusals included: whether a request
    for one result would be accepted and the person's latest one for it, requesting, withdrawing one still pending, and —
    for a person an Approval Rule lets decide — approving, rejecting and revoking (AP-I4). Reading the person's own
    requests and those to decide is MSF-SC8.
  - A tool stands for a person only where MSF-SC8's tools stand: the list of their own Approval Requests for the result,
    the request and the withdrawal, the list of requests to decide for the three decisions.
  - The request is the screen's (app-only); reading the line beside a result is MSF-SC22's, and the withdrawal and the
    three decisions are the person's to have an agent do (MSF-SC12).
  - A result is named by its answer's `workflowId` and `index`. Only the person who asked that
    answer may request for it (DM-O14 row 2); no argument names a person, and the decider is the token's person.
  - Before the person is asked (MSF-SC6 row 2), the write's own check runs and writes nothing: what the write would refuse —
    another person's result, nothing masked, a request already live, someone else's request, a person who may not decide, a
    request in another state — is that refusal, not a question.
  - The question names the request and its days in the person's language; it never carries the reason or the rows.
  - A request these tools return names its requester by the name people see (`requestedBy`), never by an account id
    field; the undeclared inquiries and a declaration (MSF-SC11) carry no account id either — the person is the token's.
- **See**: AP-I4 · DM-O14 · MSF-SC2 · MSF-SC6 · MSF-SC8
- **Why**: quring screen offers the line beside a result and the person's own requests as quvi's screen does, and it
  has no door to quvi but the data surface; one computation keeps who may request and who may decide the same on both
  screens.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApprovalRequestService#checkApprove` · `ApprovalRequestService#checkCancel` · `ApprovalRequestService#checkRequest` · `McpReleaseRequestTools` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: `McpReleaseQuestionNamesTheRequestTest` · `ReleaseCheckBeforeAskingTest`
<!-- /generated -->

#### MSF-SC11 · The inquiry purpose screen tools read the settings, choose, and declare after the fact
- **Applies to**: the screen tools `GetInquiryPurpose`, `ListUndeclaredInquiries` (reads) and `ChooseInquiryPurpose`,
  `DeclareInquiryPurpose` (writes, MSF-SC6)
- **Rule**:
  - Each answers what quvi's own inquiry purpose request answers for the same person (IP-C1): the settings of the Universe
    they stand in, choosing a purpose (one line of the record, IP-I3), their own undeclared inquiries newest first, and one
    declaration for several of them (IP-I8). What the service would refuse — an option not on the list, a missing required
    reason, a key that is not the person's own undeclared inquiry in this Universe — is that refusal before the person is
    asked, and nothing is written.
  - Choosing does not carry the purpose. Its result is the confirmed choice with the Request Attribute names it is carried
    under and the Universe's timing; the caller that knows the person's sign-in carries it on their later calls (IP-I4) —
    quring in the `inquiryPurpose` argument of the data surface's tools, as web_quvi on its session.
  - The list marks the two tools whose results a caller must tell from the rest — the settings read and the choice — by a
    role in `_meta`, `_meta["com.daquv.quvi/role"]` being `inquiry-purpose-policy` and `inquiry-purpose-choice`; MCP has no
    standard place for "this result goes into the sign-in", so the key is this server's own. A caller that holds the
    person's choice on their sign-in finds the two tools by that role, never by name, and does nothing on a server that
    does not mark them. A client that does not know the key ignores it and sees the tools as before.
- **See**: IP-C1 · IP-I4 · IP-I8 · MSF-SC2 · MSF-SC6 · PID-C1
- **Why**: quring screen asks for and declares purposes as quvi's screen does, and it has no door to quvi but the data
  surface; the purpose stays the person's declaration, checked at the one place every question passes (IP-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `InquiryPurposeService#checkChoice` · `InquiryPurposeService#checkDeclaration` · `McpInquiryPurposeTools` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: `InquiryPurposeTimingTest` · `McpDataSurfaceGenericClientTest`
<!-- /generated -->

#### MSF-SC12 · What a person does to their own VOCs and Approval Requests, they have an agent do
- **Applies to**: the screen tools `ListMyVocs`, `GetMyVoc`, `ListMyReleaseRequests`, `GetMyReleaseRequest`,
  `ListDecidableReleaseRequests` (MSF-SC8), `CancelReleaseRequest`, `ApproveReleaseRequest`, `RejectReleaseRequest`,
  `RevokeReleaseRequest` (MSF-SC10), and `ReplyToMyVoc`, `WithdrawMyVoc` (writes) and `MarkMyVocSeen`
- **Rule**:
  - They are listed for the model as well as the app (`_meta.ui.visibility` is `["model", "app"]`) and stand where
    MSF-SC8 says, for the token's person; a host that relays the list to a model offers them there. Each description
    tells the model when to use it: the person asks about their VOCs or requests, or tells it to reply, withdraw or
    decide. A screen reads them; it offers none of the writes.
  - `ReplyToMyVoc(id, reply)` adds the person's reply to the Conversation of one of their VOCs, as the reporter's own
    reply does (VOC-C3); `WithdrawMyVoc(id)` withdraws one not yet answered, as the reporter's own withdrawal does
    (VOC-I6). Each is a write of MSF-SC6: the reporter's own request's refusal — another person's VOC, an answered one,
    an empty reply — comes before any question, and the question names the reply it would leave.
  - `MarkMyVocSeen(id, answeredAt?)` lowers the new-answer mark of one of the person's VOCs up to the answer shown,
    as the reporter's own opening does (VOC-C6): an answer after `answeredAt` stays new, and with none every answer so
    far is read. It asks nobody and is a read row in MCP Gateway: it changes only the person's own mark that they saw
    an answer.
- **See**: AP-I4 · MSF-SC1 · MSF-SC6 · MSF-SC8 · MSF-SC10 · VOC-C3 · VOC-C6 · VOC-I6
- **Why**: what a person does with their own records is what they tell an agent; a screen is kept for what is easier
  to see than to ask. The writes stay asked of the person on the call, as every data write is, so moving them to the
  agent opens no write a click or a model alone could make.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#checkReply` · `ChatVocService#checkWithdraw` · `McpDataPlaneService#hiddenFromOrchestrator` · `McpMyRecordTools` · `McpScreenToolCatalog#forModel` · `McpScreenToolService#listTools`
- **Tests**: `McpMyVocWriteToolsTest`
<!-- /generated -->

#### MSF-SC22 · What a person does to their Saved SQL, they have an agent do
- **Applies to**: the screen tools `ListSavedSql`, the Saved SQL writes of MSF-SC7, `GetReleaseForResult` and
  `ListUndeclaredInquiries`
- **Rule**:
  - They are listed for the model as well as the app (`_meta.ui.visibility` is `["model", "app"]`) and stand where
    they stand for the screen. Each description tells the model when to use it. Each write is a write of MSF-SC6: it is
    asked of the person on the call, and a client that cannot ask writes nothing.
  - The question of a changed SQL (`UpdateSavedSql`) says that the SQL saved now cannot be brought back and, for a shared
    Saved SQL, that it changes for everyone in the Universe: the SQL is an agent's, not the person's (MSF-SC6,
    CW-I13).
  - `RunSavedSql`, `ShapedSql` and the export tools stay app-only: an agent runs SQL with its own data tools, and the
    other two are what the person looks at or takes.
  - `RequestRelease` and `DeclareInquiryPurpose` stay app-only: the reason they send is the person's own words, and a
    question put by an agent shows one the person did not write. `ChooseInquiryPurpose` stays app-only: its choice is carried by the
    sign-in.
- **See**: MSF-SC1 · MSF-SC6 · MSF-SC7 · MSF-SC10 · MSF-SC11 · MSF-SC12
- **Why**: what a person can do on a screen they can ask for in a conversation, as long as they approve what is written.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpSavedSqlTools` · `McpScreenToolCatalog#forModel`
- **Tests**: `McpMyVocWriteToolsTest` · `McpSavedSqlToolsTest` · `McpScreenToolModelParityTest`
<!-- /generated -->

#### MSF-SC15 · A person's own reports are read as that person, by any client, and only read
- **Applies to**: the tools `ListMyReports` and `ReadMyReport` (reads)
- **Rule**:
  - `ListMyReports()` answers the reports the person owns in the Universe they stand in, newest first: `items`, each with
    `id`, `title`, `createdAt`, `shareScope` (null when personal, `USERS`, `UNIVERSE`), `folder` (`{id, name}` from the
    person's own folders, or null) and `dashboard` (whether it is the person's dashboard). A report shared to the person by
    another is not listed.
  - `ReadMyReport(id, versionId?)` answers one report the person owns: `bundle` is what the report's export gives that
    person (CR-C30) — the view file, the datasets and the Saved SQL with their parameters, as written — and beside it
    `savedSqlIds` (each Saved SQL's id by the bundle's placeholder; the bundle itself carries none, since an id means
    nothing outside this deployment), `shareScope`, `shareUserIds` (for `USERS`), `folder`, `dashboard`, `autoRefresh` and
    `versions` (the heads of its saved definitions, newest first). `autoRefresh` is null when the report's auto refresh
    (CR-C27) is off or stopped itself; otherwise it holds `cron` as stored (Asia/Seoul) or null, `intervalSec` — when there
    is no cron, the interval in effect, the deployment's floor applied — and `watched`, the watched targets' table names as
    stored, empty when it refreshes on every schedule. With `versionId` it carries that version's definition as `version`. A report the person does not own,
    including one an operator may edit for them, is refused as one that does not exist: this door reads in the owner's seat only.
  - Both stand wherever the data surface is on, `ReadMyReport` included where the deployment closed report export
    (CR-C30): it returns the Saved SQL as written to the report's owner, never to anyone else.
  - Neither runs a Saved SQL, writes, or names an App: they are general tools, the same for any MCP client, and
    `ListMyReports` is listed for the model as well (MSF-SC12).
- **See**: CR-C27 · CR-C30 · CR-I23 · MSF-SC1 · MSF-SC12 · QAP-I10 · QAP-C15
- **Why**: a report moves to an App under the rights of the person who owns it (ADR f4tbx8), and the one way the
  data surface already lets a person take a report's definition out is its export. Reading it through that same
  computation keeps one idea of what a definition holds; a tool made for one app would be a second door with its own
  rules. The export axis does not close it, because a report that worked must keep working after its owner moves it,
  and a deployment that closed export to keep files from leaving would otherwise strand every report it holds.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpReportTools` · `McpScreenToolCatalog#forModel` · `ReportExportImportService#exportReport`
- **Tests**: `McpReportToolsTest`
<!-- /generated -->

#### MSF-SC16 · A report's PowerPoint is made from the layout the caller sends, by any client
- **Applies to**: the tools `ExportReportPptx`, `PlanReportPptx` and `ReadReportFileFormats`
- **Rule**:
  - `ExportReportPptx(deck)` answers `file` — `name`, `mimeType`, `bytes` and `base64` — the PowerPoint of the deck
    sent: one slide per layout in `deck.slides`, in order, built from the layout alone. It reads no report, so an unsaved
    report and a shared one opened for reading go out as the caller saw them (CR-C31). A file over 20 MB is refused, not cut.
  - `PlanReportPptx(slide)` answers where each part of one slide stands, with the placement the file is built with, and
    makes no file (CR-C34).
  - `ReadReportFileFormats()` answers `formats` — which of `pptx`, `pdf` and `html` the deployment lets this person download
    (CR-C30). It stands for everyone. No tool makes a PDF: the browser that shows the page draws it (CR-C43).
  - The first two stand only for a person the deployment lets download reports as PowerPoint (CR-C30). All write nothing, and are
    general tools — any MCP client may call them with the same arguments, and an App declares them (QAP-C9).
- **See**: CR-C30 · CR-C31 · CR-C33 · CR-C34 · QAP-C9 · MSF-SC1
- **Why**: the layout is read from a rendered screen only the caller has, and the same placement must build the file and
  draw its preview, so the work is one server computation over what the caller sends; a tool made for one app would be a
  second door with its own rules.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpReportFileTools` · `ReportPptxWriter#plan` · `ReportPptxWriter#write`
- **Tests**: `McpReportFileToolsTest`
<!-- /generated -->

#### MSF-SC17 · What a person does on a Notification's response link, they have an agent do
- **Applies to**: the screen tools `ReadNotificationResponse` (read) and `ReportNotificationResponse` (write)
- **Rule**:
  - They are listed for the model as well as the app and stand where MSF-SC8 says, for the token's person, where the
    deployment has the Notification response (chat on). Both take the link's `token` — the `t` of the link in the
    Notification — and the link's signature, expiry and the person being of that Notification's Universe are judged by the
    same service the response screen calls, so a link that does not match, has expired or is not this person's is refused.
  - `ReadNotificationResponse(token)` answers what opening the link shows: the evidence table, who it went to and when,
    and the further rows the person may see, each with a key — the rows after the evidence table, or, when the answer says
    they were read again, that person's own result from its first row, which may overlap the evidence table. The tool's
    description has the agent say so at that boundary and give the two row counts apart. Opening changes nothing, as the link's own opening does.
  - `ReportNotificationResponse(token, reason, detail?, rows?, moreRows?)` registers a VOC for the operators. It is a write
    of MSF-SC6: what the service would refuse for the link or the input — an empty reason, no picked row and no detail —
    comes before any question, and the question names the reason it would write.
- **Also**: on quring-web the link's address opens a new conversation of the person, after they sign in, whose first message
  carries the token and asks the agent to read it with `ReadNotificationResponse`; the address itself writes nothing, so a
  mail scanner that fetches it makes no conversation.
- **See**: MSF-SC1 · MSF-SC6 · MSF-SC8 · MSF-SC12
- **Why**: a link in a mail opens a one-off input; what the person does there is what they tell an agent, as with their own
  VOCs (MSF-SC12), and the writes stay asked of the person on the call, so no write is opened to a click or a model alone.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpNotificationResponseTools` · `NotificationResponseService#checkReport`
- **Tests**: `McpNotificationResponseToolsTest`
<!-- /generated -->

#### MSF-SC18 · A report's single-file HTML is made from the document and data the caller sends, by any client
- **Applies to**: the tool `ExportReportHtml`
- **Rule**:
  - `ExportReportHtml(html, notices?, datasets?, title?, language?)` answers `file` — `name`, `mimeType` (`text/html`),
    `bytes` and `text` — the single-file HTML of the report document sent. The HTML goes as text, not base64. `datasets`
    carries the dataset answers the screen already received, `notices` the sentences the screen shows above the report,
    and `language` (`ko` or `en`, default `en`) is the language of the chart kit's words.
  - It reads no report and runs no query: an unsaved report and a shared one opened for reading go out as the caller
    saw them (CR-C31), and the file shows exactly the numbers sent (CR-C35). A dataset the caller did not send is
    answered inside the file as not bundled.
  - The file is the one CR-C35 describes, made by the same assembly the screen's download uses: it carries Chart.js and
    the kit (CR-I31), blocks every outside request, runs the report in a frame that cannot navigate (CR-I6), and
    carries no value that can end the document early. A file over 20 MB is refused, not cut.
  - It stands only for a person the deployment lets download reports as HTML (CR-C30), writes nothing, and is a general
    tool — any MCP client may call it with the same arguments, and an App declares it (QAP-C9).
- **See**: CR-C30 · CR-C31 · CR-C35 · CR-I6 · CR-I31 · QAP-C9 · MSF-SC1 · MSF-SC16
- **Why**: the document and the data are read from a rendered screen only the caller has, and one assembly must make the
  file for every surface so the screen's download and an app's never diverge; a tool made for one app would be a second
  door with its own rules.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpReportFileTools` · `ReportStandaloneHtml`
- **Tests**: `McpReportHtmlToolTest`
<!-- /generated -->

#### MSF-SC19 · A web_quvi operator screen's address, already sent out, opens a conversation that reads what it showed
- **Applies to**: the addresses `/admin/inbox/{id}` (a VOC or Issue mail), `/admin/prospector` (an anomaly mail), `/voc` (the
  reporter's own VOCs) and any other `/admin/**` address, opened on quring-web
- **Rule**:
  - After the person signs in, the address opens a new conversation of theirs whose first message says which address was
    opened and asks the agent to read what it showed with its tools — `ReadIssues`, `ReadProspector`, `ListMyVocs`, or for an
    address no message is made for, to say what the screen showed and show the same data. No screen is drawn for them.
  - Opening the address itself writes nothing: a mail scanner that fetches it has no sign-in and makes no conversation. What
    the person then changes, the agent's write tools ask them first (MSF-SC6); what a person may read there is what their
    roles let those tools read.
- **See**: MSF-SC6 · MSF-SC12 · MSF-SC17
- **Why**: the same as MSF-SC17 — the links in mails go to people, and what a person does after opening one is what they tell
  an agent; a screen is kept only for what is easier to see than to ask.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/src/main/java/com/daquv/quviweb/apps/ShellRouteController.java`
- **Tests**: none
<!-- /generated -->

#### MSF-SC20 · A person deletes their own report as that person, after being asked, and may keep its Data Endpoints
- **Applies to**: the tool `DeleteMyReport` (a write)
- **Rule**:
  - `DeleteMyReport(id, keepDataEndpoints?)` deletes one report the person owns, as deleting it on the report screen does (CR-I28 included), only after the person approves the server's question (MSF-C8). A report the person does not own, including one an operator may edit for them, is refused as one that does not exist.
  - With `keepDataEndpoints` true, the Data Endpoints only this report embeds are not deleted with it; the question says which way it goes.
  - It is a screen tool, not listed for the model: quring's own path calls it for a report already moved to an App (QAP-C15).
- **See**: CR-I28 · MSF-C8 · MSF-SC15 · QAP-C15
- **Why**: once reports become Apps there is no report screen to delete one from, and the owner's clean-up needs a door that reads in the owner's seat like `ReadMyReport`. A converted app still runs the writes its report embedded on the same Data Endpoints, so the caller that knows this must be able to keep them.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpReportTools` · `ReportCrudService#delete`
- **Tests**: `McpReportToolsTest` · `ReportDeleteRemovesItsDataEndpointsTest`
<!-- /generated -->

#### MSF-SC21 · The Question screen tools are the Inbox's answer screens' own requests
- **Applies to**: the screen tools `ListOpenQuestions`, `GetIssue`, `ListAnswerBranches`, `ListIssueAssignees` (reads) and `AnswerQuestion`, `ForwardQuestion`, `CloseWrongQuestion` (writes, MSF-SC6)
- **Rule**:
  - Each answers what quvi-data's own Issue request answers for the same person, refusals included: the open Questions of the person's Universe (oldest first, `page` 0-based, `size` 1 to 50 and 20 when absent), one Issue with its timeline, the open Branches the agent may edit from an answer, and the people an Issue may be passed to. A read carries whether the person may answer (they can edit the Semantic Layer, ISS-I10).
  - `AnswerQuestion(id, labels?, text?, branchVersionId?)` is the answer of ISS-I10, with the same guardrail on the free answer; `ForwardQuestion(id, assigneeId, note?)` assigns the Question and then leaves the note as a comment; `CloseWrongQuestion(id, reason)` closes it as Not planned with the reason as its comment. Each is a write of MSF-SC6: what the Issue request would refuse — a closed or answered Question, a pick that is not an option, two picks on a single-pick Question, nothing picked and no free answer, a Question of another Universe, a Branch that is not an open one, an assignee who does not handle Issues, an Issue that is not an open Question, a person whose role does not allow it — comes before any question, so nobody is asked about a write that cannot happen.
  - If the assignment is made and only the note fails, the result says the Question was passed on and carries the refusal of the note; the assignment is not undone.
  - The question each write asks names the Issue and what is written (the labels, the free answer, the note or the reason) in the person's language; it never carries the evidence SQL.
  - The tools are app-only (MSF-SC1): the screens of the Inbox call them as the person, and the person's agent is not offered them. They stand for a person who holds an Issue-reading role.
- **See**: ISS-C14 · ISS-I10 · MSF-SC1 · MSF-SC2 · MSF-SC6
- **Why**: quring's Inbox screens reach quvi-data only through the data surface, and a Question is answered by whoever the notice reached, outside any conversation. One computation keeps who may answer, what a valid answer is and what is refused the same as on quvi's own Issue request, and asking on the call keeps the click from being the one write on the surface nobody was asked about.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController#answerDraft` · `IssueController#requireAnswerer` · `McpQuestionTools` · `McpScreenToolCatalog`
- **Tests**: `McpQuestionToolsTest`
<!-- /generated -->

#### MSF-SC23 · The Pipelines screen's preview is a screen tool, so its sample reaches the person and no agent
- **Applies to**: the screen tool `PreviewPipeline` (a read)
- **Rule**:
  - `PreviewPipeline(definition, pipelineId?, stream?)` answers what a preview gives (DP-C4), the masked sample records
    included. It stands for a System Admin only (DP-C1).
  - It is app-only (MSF-SC1). Its `content` leaves the sample out; the whole result is in `structuredContent`, so a host
    that ignores the mark still hands a model's text no record.
  - It takes no source key: the one saved with the Pipeline is used, by DP-I9. A definition that holds one is refused.
- **See**: DP-C1 · DP-C4 · DP-I9 · MSF-SC1 · MSF-SC2
- **Why**: the agent's preview (`EditPipelines` op test) gives the fields only, since the records are customer data; the
  person writing the mapping has to see what the source sends.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpPipelinePreviewTool` · `McpScreenToolCatalog`
- **Tests**: `McpPipelinePreviewToolTest`
<!-- /generated -->

## 8j. The one door

**One MCP door for quvi-data's tools.** The data plane and the management plane differ only in who calls which tool
for which work, so the server serves them as one surface. The Suggest tools that stood in for an edit tool fold
into that edit tool: the server, not the tool name, decides whether a call writes or leaves a Suggestion.

#### MSF-OD1 · Every path is the one door
- **Applies to**: any request on `/mcp/data` or `/mcp`
- **Rule**: expose ONE on every path: one catalog, one session, one `serverInfo.name` (`quvi-data`). An App's manifest names the operator tools under that same `quvi-data` (QAP-C1); no tool is announced under `quvi`. A session opened on
  one path continues on the others. `/mcp` stays accepted because client configuration on workers'
  machines names it; the door has no other path, and the former operator surface's `/mcp/quvibot` is none of them (it is
  answered as no door, not as an alias). A token whose audience is the door's address, `/mcp` or the base address stands at
  the door; one whose audience is `/mcp/quvibot` is refused. A Branch-reading connection
  is DATA too (MSF-ID15): it is an answering agent's, which takes no operator tool and moves no Branch
- **Why**: the two doors were a preset fixed in the server: what a person may do is their role and the work they are
  doing, not the address they connected to. A client already configured must not have to move — except the former operator
  surface's, which was kept as an alias for a while and is now cut by decision: a server registered at `/mcp/quvibot` and the
  tokens issued for that audience stop working, and the client consents again at `/mcp/data`.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthServer#acceptsResource` · `McpServer#surfaceOf` · `McpServerController#door`
- **Tests**: `McpOneDoorBoundaryTest` · `McpSurfaceDoorTest`
<!-- /generated -->

#### MSF-OD2 · Identity is the access token alone; the operator tools are filtered tool by tool, with no floor at the door
- **When**: `initialize` or any later call on ONE
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | expose |
|---|---|---|---|
| 1 | no valid access token (an api key with `X-Quvi-User-Id` and a password included: none of them is an identity here) | yes, 401 | — |
| 2 | the person holds none of the curation readers' roles and not Access Admin (the floor of the operator tools, MSF-I15) | no | the data tools only, no operator tool; a call to an operator tool fails the call |
| 3 | otherwise | no | the data tools, and each operator tool the person's roles carry, as the operator tools' own role table decides it tool by tool |

- **Also**: a handler that measures the role again when it runs still does. The roles are re-read on every call, so a
  role an Access Admin revokes leaves the list and the calls at once.
- **Why**: a door-wide floor would keep out the person who only asks for data, and the per-tool table already keeps every
  write from a role that may not make it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOneDoorTools#notForThisRole` · `McpServerController#doorMethod` · `ToolAccess#of`
- **Tests**: `McpOneDoorBoundaryTest`
<!-- /generated -->

#### MSF-OD3 · One list; a name on both halves is the data tool, and each tool keeps its half's policies
- **Applies to**: `tools/list` and `tools/call` on ONE
- **Rule**:
  - The list is the data tools (§8, §8a, §8c and the other `/mcp/data` sections) followed by the operator tools
    (MSF-C2, §8g), each as its own surface would offer it to this person.
  - A name both halves offer (`ListTables`, `GetTableSchema`, `ExecuteSql`, `RetrieveCodeMapping`) is listed once,
    as the data tool, carrying the person's Access Rules and Masking. An argument only the operator tool declares is added to that entry, and a call that carries one runs the operator tool.
  - `ListTables` and `GetTableSchema` show a person who also gets the operator tools' reads of the Semantic Layer the raw
    text, citation brackets included, still under that person's Access Rules and Masking; anyone else gets names only (SL-I34).
  - Each tool follows the Tool Policy, Guardrail and Audit Log surface name of its half: `quvi-data:<tool>` for a data
    tool and `quvi:<tool>` for an operator tool, so policies written before the door merged hold as they were.
  - ONE drops what either half drops (MSF-I14).
- **Why**: a data tool is the contract every user's client relies on, and the person's own Access Rules must not give
  way to an operator tool variant of the same name. The edit tools replace the whole text these reads showed, so text
  read without its citations would be saved without them. Policies keyed by surface name are the operator's existing settings.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOneDoorTools#merge` · `McpOneDoorTools#takesOnlyDataArguments` · `McpServerController#dataHalf` · `McpSurface#halfOf`
- **Tests**: `McpOneDoorEditorReadsCitationsTest` · `McpOneDoorToolsTest` · `McpSurfaceDoorTest`
<!-- /generated -->

#### MSF-OD4 · The connection's Branch is the person's, and the data tools read it
- **Applies to**: ONE
- **Rule**: pin, fork, promote and switch are MSF-I1, MSF-I2 and MSF-C5 as they are: the connection starts on main, the
  first write forks a Branch and pins it, and a person may switch. The `branch` prompt is listed only to a curation
  reader. While the connection is pinned to a live Branch of its Universe, the data tools that read the Semantic Layer
  read that Branch and their result names it; a gone or stale pin makes them read main, with nothing named. A connection whose URL names a Branch is not ONE but DATA, and reads that Branch (MSF-ID15).
- **Why**: on one door the same agent reads and edits the Semantic Layer; reading main while editing a Branch would
  check every edit against the definitions it replaced. The pin is the person's, kept across connections, so a data
  answer in another client can follow a Branch the person moved to elsewhere; named, it is not taken for main's.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService#branchOf` · `McpDataPlaneService#withBranchRead` · `McpServerToolService#callTool`
- **Tests**: `McpOneDoorDataToolsReadTheBranchTest`
<!-- /generated -->

#### MSF-OD5 · One `instructions`; the operator tools' guidance is a skill
- **Applies to**: `initialize` and `server/discover` on ONE
- **Rule**: `instructions` are DATA's (MSF-IC4 and the Semantic Context memory of MSF-IC1 included), plus one
  sentence pointing to the `quvibot` skill. That skill is offered only to a person who gets the operator tools
  (MSF-OD2): it carries their operating guidance.
- **Why**: a client loads `instructions` on every turn and a skill only when the work calls for it; a person who only
  asks for data should not carry the operating manual.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#resolve` · `McpServer#INSTRUCTIONS_ONE`
- **Tests**: `McpOneDoorBoundaryTest`
<!-- /generated -->

#### MSF-OD6 · One edit tool; the server decides whether a call writes or leaves a Suggestion
- **When**: `tools/call` on ONE of an edit tool that has a Suggest tool (`suggestion.md` SG-I13), or of that Suggest
  tool's name
- **Evaluation**: first matching row, top to bottom

| # | Condition | apply | leave in the queue | fail the call |
|---|---|---|---|---|
| 1 | the call names the Suggest tool | no | as that Suggest tool does | as that Suggest tool does |
| 2 | the person's roles do not carry the edit tool and do not carry its Suggest tool | no | no | yes, not given to this role |
| 3 | the person may save the screen's setting area **and** the call names an `area` | yes, asking the person first as MSF-C8 | no | no |
| 4 | the call leaves a Suggestion — the person's roles do not carry the edit tool, **or** the call says `suggestOnly: true` — **and** it has no `reason` | no | no | yes, naming `reason` |
| 5 | the call leaves a Suggestion as in row 4 | no | yes, with the same arguments | no |
| 6 | otherwise | yes, on the connection's Branch or after asking the person as MSF-C8 | no | no |

- **Also**: nothing else decides it — not which client calls, not who is said to be watching, not a `_meta` key. A
  Suggestion's result is the Suggest tool's (`applied: false` and its id), marked with why it was suggested. The list shows the edit tool only, with
  `suggestOnly`, `reason` and `said` added to its arguments; the Suggest tool's name is still accepted, so Suggestions
  already stored and clients that call it keep working. The Eval Case Suggest tools have no edit tool to fold into:
  they are the writers themselves, and stay as MSF-C11 has them.
- **Why**: two definitions of one change made the caller pick by its own role, which the server already knows. The
  server is a standard MCP server that any agent attaches to, so a call is the same call whoever sends it: whether it
  writes is the person's role and the arguments. A write that needs confirming is asked of the client as MSF-C8 does,
  and getting the person's answer is the client's work; the server has no notion of a call that nobody watches.

<!-- generated: spec-links — do not edit -->
- **Code**: `ComponentFactory#buildOneDoorToolSurface` · `McpServerToolService#routeOnOneDoor`
- **Tests**: `McpOneDoorEditRoutingTest`
<!-- /generated -->

#### MSF-OD7 · The operator tools keep their structured shape on the door
- **Applies to**: `tools/list` and `tools/call` on ONE
- **Rule**:
  - A tool keeps the structured shape of the half it comes from. An operator tool is listed with its `annotations` and
    `outputSchema`, and its successful result carries `structuredContent` beside the unchanged `content` (MSF-C10), so
    an App that reads `structuredContent` gets it through the door. A data tool is as MSF-DC4 has it.
  - A name both halves offer is the data tool's (MSF-OD3): the door lists no schema keyed to the operator tool of that name
    and adds no `structuredContent` to the data tool's result. A call that carries an argument only the operator tool declares
    runs the operator tool, and its result is the operator tool's, structured.
  - The merged edit tool (MSF-OD6) answers in two shapes, a write and a Suggestion, so it lists `annotations` and no
    `outputSchema`; its result carries `structuredContent` in both shapes, and a call by the Suggest tool's name does too.
- **Why**: a screen that draws the operator tools' results needs their structure from the one door as it had from the door that
  carried only the operator tools, while a schema keyed by name would misdescribe a data tool that shares a name with an
  operator tool, or one of the two shapes of the merged edit tool.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpBotToolResults#attach` · `McpBotToolResults#describe` · `McpServerController#withStructuredContent`
- **Tests**: `McpOneDoorStructuredResultsTest`
<!-- /generated -->

## 8k. Eval tools (part of the operator tools' half of the one door)

**Tools through which an agent outside quvi-data runs the Eval Cases itself and has quvi-data judge and record each
answer** (`eval_infrastructure.md` §14). The agent that drives the run follows the Eval skill; quvi-data hands out
questions, judges deterministically against Gold and records.

#### MSF-EV1 · Eval tools are alike for every client
- **When**: `tools/list`, `tools/call` or the Skills extension's reads on ONE
- **Rule**: expose `StartEvalRun` and `SubmitEvalAnswer` with the operator tools (MSF-C2; in the operator tools' half,
  MSF-OD3), to each person holding a role that may run Eval Cases (any Curator role, not Auditor) whom their Tool Policy
  lets through; offer the Eval skill through the Skills extension to a person who gets the operator
  tools (MSF-OD2), beside the `quvibot` skill. MCP Gateway has a `quvi:<tool>` row for
  each, both as writes, neither wired to the agent; they follow those rows as the operator tools' half does. A call passes
  Guardrail, the Tool Policy and the role, and writes one Audit Log line `tool.<name>` with the caller as actor,
  whether it ran or was refused; the line carries counts and coordinates, never the SQL. An argument the tool does not
  declare is refused before it runs. They run no model, so the surface keeps them (MSF-I14).
  DATA never offers them or the skill.
- **Also**: the tools are for the model of the client that drives the run, so they are not app-only. Where the
  operator guidance names how to verify edits — the `quvibot` skill (MSF-OD5) — it
  names the Eval skill as the way to measure edits.
- **Why**: one surface stays one MCP server, answering every client alike. Running Eval Cases takes a role that may run them, so measuring with an outside
  agent takes the same role. The data surface is the one being measured, so it never carries the means to grade itself.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#resolve` · `McpEvalCatalog` · `McpEvalToolService#listTools` · `McpGatewayService` · `McpServer#quviBotGuide` · `McpServerController#operatorTools` · `McpServerController#setEvalTools`
- **Tests**: `McpEvalToolsStandWithTheMcpServerTest` · `TheEvalSkillGoesToTheOutsideAgentOnlyTest`
<!-- /generated -->

#### MSF-EV2 · The operator tools still answer to a renamed Eval tool's former name
- **When**: `tools/call` on the one door names a former name of a renamed Eval tool — `ReadAgentTest`, `RunTest`,
  `SuggestAddTestCase`, `SuggestEditTestCase`, `SuggestDeleteTestCase`, or the former name of an Eval App tool
  (`ListTestRunPage`, `GetTestRunSummary`, `ListTestCases` …)
- **Then**: call the current tool instead (`ReadEval`, `EditEval`, `SuggestAddEvalCase`, `ListEvalRunPage` …) — the same
  Tool Policy, Guardrail and Audit Log line as a call by the current name
- **Otherwise**: a name is matched as it is
- **Also**: `tools/list` shows only the current names. The agent inside quvi-data takes only the current names; its
  wiring moves through the seed's former names, and a Tool Policy stored under a former name moves once at startup
  (DL-A2). A call that still sends a former argument name (`testIds`, `testId`, `testRange`) is read as the current
  one (`evalCaseIds`, `evalCaseId`, `evalCaseRange`).
- **Why**: an outside client keeps tool names and argument names in its own configuration and scripts, which quvi-data
  cannot rewrite; a Tool Policy left under a former name would stop gating the renamed tool.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerToolService#currentName`
- **Tests**: `FormerEvalNamesAreStillReadTest` · `TheReadToolAnswersToItsFormerNameTest`
<!-- /generated -->

## 9. Out of scope

- **Tool surfaces that need a person's judgment on the spot are not opened.** Such tools block a thread until the judgment comes and
  ask the person on the console, but the forward transport has no server-to-client channel (§7). Dropping that question and taking the
  judgment as an argument would let **the driving frontier agent approve its own output**, which defeats the judgment window. Moving
  judgment to an asynchronous queue is a new MCP-only judgment model and a separate matter (ADR 0077 §2 (라)).
- **Customer data write or DML tools**: another domain. (Management-plane Semantic Layer and context writes stay inside the Universe
  and never write main directly, MSF-I1.)
- **Reintroducing the reverse queue transport**: retired (`proxy.md` §5); this spec is forward only.
- **SSH-based management paths**: often blocked by customer access control, and MCP is the proper route.
- **Customer-side client implementations**: customer assets.
- **Sharing what a session has gathered between instances** (kept results, DEP-A3). The connection itself goes along (MSF-I16).
- **The MCP client direction** (consuming outside tools): `mcp_client.md`.
- **OAuth 2.1 with authorization from a connection-ownership list**: not adopted (ADR 0158 §2, discarded approach (나)); the bullet
  says identity is set by the same 2-layer as REST (MSF-ID1). decide: this rejection stands as written, beside the §8b authorization
  server, which is a different design / the bullet no longer holds, since MSF-ID1 and §8b make an OAuth access token the identity.

## Appendix

### Open questions

- **MSF-IR6 — who does a session belong to?** MSF-ID1 pins one person per session and refuses another person's token with 401; the
  Data Endpoint rule says a session is shared by many people, identity coming from each call's header with none in the session.
- **§9, OAuth bullet — does the rejection of OAuth 2.1 still stand?** It cites MSF-ID1 for "identity is 2-layer like REST", while
  MSF-ID1 and §8b make the person's OAuth access token the identity.
- **The session-death axis is closed, and the stateless revision is served (MSF-I13, MSF-T7).** Reconnect continuity
  landed on the channel pointer and the human window on the `branch` prompt (ADR 0051); Branch as a tool argument was not
  adopted. Left:
  - **Which session versions to speak.** `initialize` still negotiates `2025-06-18` or `2025-03-26` and answers
    `2025-11-25` with `2025-06-18`. Whether to add `2025-11-25`, and when quvi-data's own client (the
    client direction) moves to the stateless revision, is undecided; the constants are kept separately (MSF-T4).
  - **Two first writes on a main pin at once, on different instances.** Within one instance the fork waits per
    (person, Universe) and the later write takes over the earlier one's Branch (MSF-I2 row 4); across instances nothing
    makes them wait, so each can fork a Branch and the pointer keeps the later one. Whether to serialize across
    instances waits for a case.
- **Proxy wiring detail (MSF-I7).** Transparent pass-through is settled (credentials and `Mcp-Session-Id` both ways, no reissue). Left:
  where to terminate (nginx or web_quvi; MSF-I7 names web_quvi's proxy) and aligning session lifetimes.
- **Retiring the `/mcp` alias (MSF-I10).** The server cannot confirm client configs have moved to the canonical path
  (access logs only hint). Remove them after alias traffic is seen to stop.
- **Tool surfaces that need a person's judgment (§9).** Moving judgment to an asynchronous queue starts as a separate matter when real demand comes; until
  then such tools stay on channels a person watches.
- **Data plane catalog tools (§8).** Schema and context reading tools are added after the UX-I5 judgment, once an agent that calls them
  exists (ADR 0158).
- **Identity layer (D6).** The MCP session pins the userId at `initialize` (MSF-OD2) and the store carries Branch continuity
  (MSF-I4), so no separate identity layer is needed; only the Audit Log format remains.
- **Scoped egress redaction (MSF-A2).** None today; dormant until a real need arrives.
- **Who may receive a notification (MSF-IN1)?** Settled: the operator names recipients per Universe and the agent picks by name;
  each recipient may carry SQL conditions run as the caller (`notification.md` I4–I6). Left: the body holds rows seen under the
  caller's permissions and masking, so a recipient outside the caller's own reach can see what their own permissions would not. The
  operator who names the recipient accepts that; whether a recipient should instead be checked against the rows' Access Rule is open.
- **Can artifacts and canvases actually call `CallDataEndpoint` (MSF-IR1)?** Whether Claude artifacts, ChatGPT (MCP Apps widgets) and
  Gemini canvases can call remote MCP tools from app code, directly or relayed by the host, and whether auth carries the viewer's
  identity, differs by product and plan and is unverified. Remote MCP must be reachable from the vendor cloud, so closed-network and
  on-premises deployments are blocked. Record a per-product table, then decide whether a direct `fetch` path is needed (and how to set
  up calls with no delegated auth).
