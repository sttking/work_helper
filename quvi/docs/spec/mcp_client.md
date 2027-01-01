# MCP Client — Business Intent

> ID prefix: MC
> Related: ADR [`0007`](../adr/0007-action-seam-mcp-thin-waist.md) (decision context and reasons),
>   `mcp_server_forward.md` (the opposite axis).

## 1. Purpose / Why

An agent of quvi-data must be able to use tools that outside systems provide *in the same conversation*: to
call an outside action as the analysis indicates, or to pull in outside knowledge or computation. This domain
fixes how quvi-data, as an **MCP (Model Context Protocol) client**, *discovers* and *calls* such servers' tools. quvi-data
does not reimplement their policy, it *only calls*: the remote server owns the tool's spec, behaviour and policy,
and quvi-data holds only the *connection info*: the action side of *the Semantic Layer describes, authorization
enforces*. The wider frame (business policy stays with the action system, transport-not-policy, MCP as the thin waist) is
ADR 0007; a write through SQL runs only as `sql_execution.md` SX-C6 allows (ADR ettnq4).

The same list holds a second kind, the **Webhook**: an outside URL quvi-data tells that something happened, with one
POST. It is not an MCP server and contributes no tools, but it is an outside connection registered by the same
people, so it shares the list, the MCP Server Version request and approval (MC-I9) and on/off. Other features
pick a Webhook by its Alias and hand it values to send (MC-C8); they never hold a URL.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| enabled | An MCP server that discover sees and calls reach. |
| disabled | An MCP server that discover skips; calls to it fail (MC-C4). |
| pending | An MCP Server Version awaiting approval. |
| in use | The MCP Server Version on the server's stored row. |

### Actions

| Action | Meaning |
|---|---|
| discover | Call `initialize`/`tools/list` on the enabled MCP servers and register the results (MC-C2). Runs once at startup and on refresh. |
| refresh | A person triggers discover by hand, for all servers or one. |
| register | Put a discovered tool into the registry under its namespaced name. |
| drop | Remove a server's tools from the registry. |
| resolve | Turn a tool name into the definition the LLM sees: name, description, input schema. |
| call | Send `tools/call` to the origin server under the raw remote name; return the result text as tool-result. |
| surface | Return an error to the agent as a tool-result, not failing the turn. The one exception is a call that needs the person's consent (MC-C5). |
| request | Submit an MCP Server register, edit, delete or revert, kept as a new MCP Server Version. |
| approve | Put a pending MCP Server Version in use. |
| reject | Decline a pending MCP Server Version; by its requester, a withdrawal. |
| refuse | Turn an input away with an error; nothing changes. |
| warn | Accept, and tell the person what quvi-data will ignore. |
| store | Save a person's OAuth grant, encrypted (MC-C5). |
| send | POST once to a Webhook's URL with its body template filled (MC-C8). |
| test send | Send once with sample values, for a person checking a Webhook (MC-C9). |

### Other terms

- **MCP server**: an outside system quvi-data consumes tools from; quvi-data holds its alias, transport, endpoint, auth.
- **alias**: an MCP server's unique alias; the prefix of its tools' namespaced names.
- **tool spec**: a tool's name, description and input schema from `tools/list`.
- **namespaced name**: `{alias}__{remote tool name}`; quvi-data's identifier of an MCP tool, and the name the LLM sees.
- **registry**: the in-memory authoritative snapshot of discovered MCP tools, keyed by namespaced name.
- **native tool**: a tool quvi-data defines itself and stores in the DB.
- **server.json**: the MCP Registry standard's server description: name (`namespace/name`), version, description,
  coordinates (`remotes`), declared headers. It carries no values (keys, tokens).
- **MCP Server Version**: the server.json and quvi-side connection fields (alias, auth) one request left for a
  server, numbered per server (`r1`, `r2` …); for a Webhook, its definition in place of server.json. The `version`
  inside server.json is the publisher's, a separate value.
- **Webhook**: an entry of the MCP Server list whose definition is a name, a description, an Alias, an `https`
  URL, headers and a body template; it is sent with POST.
- **secret header**: a Webhook header whose value is kept outside MCP Server Version (MC-I12).
- **body template**: the JSON a send POSTs, with placeholders filled per send (MC-C8).
- **approval on**: the deployment requires approval of MCP Server requests (`quvi.mcp.approval-required`).

## 3. Invariants

#### MC-I1 · The remote server owns the tool spec
- **Applies to**: every MCP tool's name, description and input schema
- **Rule**: they are not copied into quvi-data's DB; the registry is the runtime authority.
- **Why**: a copy of spec or policy drifts from the remote; the outside system owns policy (ADR 0007 §2(6)).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpToolDiscoveryService#refresh` · `McpToolRegistry` · `NodeConfigResolver#resolveToolDefinition`
- **Tests**: none
<!-- /generated -->

#### MC-I2 · MCP tools are identified only by namespaced name
- **Applies to**: every path that exposes, selects or calls an MCP tool (always `{alias}__{remote name}`)
- **If all**:
  - the namespaced name is already registered by another tool
- **Then**: do not register the later one (the first wins); log the overlap
- **Otherwise**: register it
- **Also**: servers are visited in a fixed order, so one configuration yields the same winner at every startup.
- **Why**: equal raw names across servers, or with a native tool, must not collide. Dropping both would let one
  duplicated alias take a healthy server's tools down too. The overlap signals a duplicate alias.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpToolDiscoveryService#refresh` · `McpToolRegistry#namespacedName` · `McpToolRegistry#rebuild`
- **Tests**: `McpToolNameOverlapFirstWinsTest`
<!-- /generated -->

#### MC-I3 · An MCP tool meets the same tool contract as a native tool
- **Applies to**: the agent loop
- **Rule**: the loop cannot tell a native tool from an MCP one; an MCP tool is "one more handler".
- **Why**: tool calling stays fully general; MCP must not branch the agent loop.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpToolHandler` · `ToolDispatcher#executeTool`
- **Tests**: none
<!-- /generated -->

#### MC-I4 · Discovered is not callable: a node must select the tool
- **When**: a node's turn offers or calls an MCP tool
- **If all**:
  - the node's tool list holds its namespaced name
- **Then**: resolve and call it like any tool
- **Otherwise**: it is not offered, and the node's tool-boundary check blocks calling it, even if registered
- **Why**: discovery is not authorization; discovery and activation are separate steps.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpToolHandler#canHandle` · `NodeConfigResolver#loadToolDefinitions`
- **Tests**: `ComponentFactoryTest`
<!-- /generated -->

#### MC-I5 · A discovery failure is isolated
- **When**: discover fails for one MCP server
- **Then**: discover and register the other servers; startup goes on
- **Otherwise**: —
- **Why**: MCP is an add-on; one outside server's outage must not lower quvi-data's availability.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpConnectionManager#resync` · `McpConnectionManager#runLoop` · `McpToolDiscoveryService#refresh`
- **Tests**: `McpConnectionManagerRecoveryTest` · `McpToolRegistrySliceIsolationTest`
<!-- /generated -->

#### MC-I6 · A failed tool call never kills the conversation
- **When**: an MCP tool call runs
- **If any**:
  - the tool is not registered
  - the connection fails
  - a protocol error occurs
  - the remote tool returns an error
- **Then**: surface the error, and the agent keeps reasoning
- **Otherwise**: return the result text as the tool-result
- **Also**: the one exception is a call that needs the person's consent (MC-C5): it is not folded into a tool-result.
- **Why**: an outside failure is an expected runtime condition, not a crash reason.

<!-- generated: spec-links — do not edit -->
- **Code**: `HttpMcpToolClient#callTool` · `McpToolHandler#execute` · `McpToolService#callTool` · `ToolDispatcher#executeTool`
- **Tests**: `McpConsentPropagationTest` · `McpDisabledServerToolsClosedTest`
<!-- /generated -->

#### MC-I7 · quvi-data writes through SQL only on a person's approval; business side effects come from tools that own the policy
- **Applies to**: the data plane (query answering, tool calling) and everything outside it
- **Rule**:
  - quvi-data runs a statement that is not read-only only by SX-C6: through `ExecuteSql`, on a DB Source with writes on,
    when a person approves that statement. No other path writes through SQL (YJ-A6), and an MCP tool call does not
    change quvi-data's domain state.
  - Side effects (a write tool) are the remote tool's property. The client does not tell read tools from write
    tools: a tool the node selected is called by the same path (MC-I3, MC-I4).
- **Why**: two kinds of policy bound a write. Access policy (who may read or write what in a DB) is quvi-data's to
  enforce, and SX-C6 puts a person before each write (ADR ettnq4). Business policy (limits, approvals, business rules)
  is already in the action system; enforcing it through SQL would make quvi-data a second copy of that policy or the policy
  layer itself (ADR 0007 §2(1)(2)), so a write that business policy bounds goes to that system's tool.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpToolHandler` · `McpToolService#callTool` · `SqlReadOnlyGuard#check`
- **Tests**: none
<!-- /generated -->

#### MC-I8 · The registry hands out a consistent single-point view
- **Applies to**: every read of the registry while discover updates it
- **Rule**: a reader sees the list before or after an update, never half of one. **The unit of update is one
  server**: rediscovering one leaves the others' lists, and one whose discovery failed keeps its previous list.
- **Why**: a half-updated list belongs to no point in time. A whole-registry unit breaks MC-I5: one server's
  failure would drop the others' tools.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpToolRegistry#all` · `McpToolRegistry#rebuild` · `McpToolRegistry#replaceServer`
- **Tests**: `McpToolRegistrySliceIsolationTest`
<!-- /generated -->

#### MC-I9 · With approval on, an MCP Server change reaches the connection only after a non-requester approves
- **When**: a person decides a pending MCP Server Version, approval on
- **If all**:
  - the person holds the Universe Admin or System Admin role
  - the person is not its requester
- **Then**: approve it
- **Otherwise**: refuse the approval; the requester may still reject it (withdrawal)
- **Also**:
  - before approval a new registration stays disabled: discover skips it and it cannot be enabled
  - an edit or revert request leaves the version in use; a delete request leaves the server
  - a server has at most one pending MCP Server Version
  - with approval off, a request is approved on the spot in the requester's name; history has the same shape
  - a Webhook goes through the same flow; its definition is its MCP Server Version
- **Why**: an outside connection changes the agent's range of action through its tools; one person's mistake must
  not reach every conversation at once. A Webhook's URL decides where quvi-data's data goes, the same weight.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerVersionService#approve` · `McpServerVersionService#requestRegister` · `McpServerVersionService#setEnabled` · `RemoteMcpServerController#approve`
- **Tests**: `McpServerApprovalTest` · `McpServersSettingAreaTest`
<!-- /generated -->

#### MC-I10 · server.json stands a registration only in a shape quvi-data can connect to
- **Applies to**: the server.json of a request
- **Evaluation**: first matching row, top to bottom

| # | Condition | register | warn |
|---|---|---|---|
| 1 | `remotes` has no `streamable-http` entry (only `packages` (local run) **or** `sse`) | no, refuse | — |
| 2 | the `streamable-http` url contains a variable | no, refuse | — |
| 3 | `remotes` has two or more `streamable-http` entries | decide: no, refuse / yes, with the first | decide: — / yes |
| 4 | `headers` are declared | yes | yes: quvi-data connects only with NONE **or** OAUTH, keeping no fixed header values (MC-A3) |
| 5 | otherwise | yes | no |

- **Why**: an unconnectable server standing "in use" reads to the operator as a working connection.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerJson#parse` · `McpServerJson#pickRemote`
- **Tests**: `McpServerJsonTest`
<!-- /generated -->


#### MC-I11 · A Webhook contributes no tools and is never discovered
- **Applies to**: every Webhook in the MCP Server list
- **Rule**: discover, refresh and the connection test skip it. Its URL receives only sends and test sends.
- **Why**: discovery POSTs `initialize` to the URL, and a Webhook URL treats every POST as a fire (a Routine run,
  a ticket); a listing would turn into a notification.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpConnectionManager#resync` · `McpToolDiscoveryService#connectable` · `McpToolDiscoveryService#refresh` · `RemoteMcpServerController#test`
- **Tests**: `WebhookSecretOutsideVersionTest`
<!-- /generated -->

#### MC-I12 · A Webhook's secret header values never enter MCP Server Version
- **Applies to**: the value of every secret header
- **Rule**:
  - it is stored outside MCP Server Version, encrypted like the OAuth client secret (SEC-I1), and travels only in
    its own request, never in the request that carries the definition.
  - a person types it; an agent never supplies it and it never passes through one (MC-C11).
  - nothing returns it: screens and the operator tools' reads show only whether a value is stored, and approvals, the
    MCP Server Version history and Resources Version hold the header name only (RV-I4).
  - it takes effect at once, without approval. A blank value keeps the stored one.
  - a header whose name marks a credential (`Authorization`, `Proxy-Authorization`, `Cookie`, or a name request
    records mask as secret) must be secret (MC-C7).
- **Why**: an approver must see where data goes (URL, header names) without seeing the token, and a token
  rotation must not wait on an approver. A value inside the definition would sit in every history row and every
  approval.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerVersionService#setWebhookSecrets` · `RemoteMcpServerController#setWebhookSecrets` · `WebhookDefinition#normalized` · `WebhookSecretStore`
- **Tests**: `McpServersSettingAreaTest` · `WebhookSecretOutsideVersionTest`
<!-- /generated -->

#### MC-I13 · A send goes only to an approved, enabled Webhook picked by Alias
- **When**: a feature asks to send to a Webhook
- **If all**:
  - the Alias names a Webhook
  - the Webhook has an MCP Server Version in use
  - the Webhook is enabled
- **Then**: send with the definition in use (MC-C8)
- **Otherwise**: do not send; return the failure, never an exception
- **Why**: a URL handed in by a feature bypasses approval. Picking by Alias keeps every outbound POST on a
  reviewed address, and keeps a secret header from riding to an address nobody approved.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerVersionService#webhook` · `WebhookSender#send`
- **Tests**: `WebhookSecretOutsideVersionTest` · `WebhookSenderPostTest`
<!-- /generated -->

#### MC-I14 · A tool whose name the LLM would refuse is not registered, and the person sees which and why
- **Applies to**: every remote tool whose namespaced name breaks the LLM's tool name rule (letters, digits, `_`,
  `-`, at most 64 characters), at discover and at the connection test
- **Rule**:
  - discover does not register it and does not rename it to fit.
  - the person can see, for each MCP Server, every tool its last discover left out and why, until a later discover
    leaves none out. The connection test warns of them before anything is saved.
  - the reason tells whether the Alias can fix it: a name too long only with the Alias names the Alias length at
    which it fits; characters in the remote name, or a remote name too long on its own, cannot be fixed in quvi-data.
  - an Alias a person types is refused unless it is letters, digits, `_`, `-`, at most 32 characters, without `__`;
    an Alias derived from the name follows the same rule.
- **Why**: one such tool on a node fails every model call of that node at the provider, and that reads as a
  Agent fault, not an Alias one. A renamed tool is no longer the name the remote knows, so its call would reach
  another tool. A tool left out with only a log line looks to the operator like a remote that dropped it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpConnectivityTester#test` · `McpServerVersionService#aliasFrom` · `McpToolDiscoveryService#refresh` · `McpToolRegistry#checkName`
- **Tests**: `McpToolOutsideTheNameRuleIsShownTest`
<!-- /generated -->

## 4. Contracts

#### MC-C1 · MCP Server register, edit and delete requests
- **Applies to**: a request on the MCP Server management surface: the MCP Servers screen, or a confirmation card (MC-C11)
- **Rule**:
  - the caller gives a server.json (absent it, quvi-data builds one from name, version, description, endpoint) and the
    quvi-side fields (alias, auth); for a Webhook, its definition and Alias (MC-C7). The request is kept as a new MCP Server Version and reaches the server's row
    only when approved (MC-I9). A revert requests a past MCP Server Version again, by the same path.
  - the tool list is not an input; discover fetches it. After a connection change the caller triggers refresh.
  - **enable/disable, the OAuth client secret and a Webhook's secret header values are outside MCP Server Version**
    and take effect at once. A secret never travels in the same request as other fields.
  - a registration is an MCP Server or a Webhook, and a later request does not change which.
- **Why**: a partial update must neither erase the secret nor store the masking string as its value.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerVersionService#requestRestore` · `McpServerVersionService#toEntry` · `RemoteMcpServerController#setOauthSecret`
- **Tests**: `McpServerApprovalTest`
<!-- /generated -->

#### MC-C2 · Discovery
- **Applies to**: one discover; no input (the enabled set is implicit); output, the namespaced tool set
- **Evaluation**: first matching row, top to bottom, per server

| # | Condition | register | drop |
|---|---|---|---|
| 1 | the server is disabled **or** deleted | no | yes |
| 2 | its `tools/list` fails | no; its previous list stays | no |
| 3 | otherwise | yes; the fresh list replaces the previous one | no |

- **Also**: a refresh naming one disabled server is refused, and that server's tools are dropped (MC-I9).
- **See**: MC-I5, MC-I8
- **Why**: one server's failure must not fail all of discovery.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpConnectionManager#runLoop` · `McpToolDiscoveryService#refresh` · `McpToolRegistry#retainServers`
- **Tests**: `McpDisabledServerToolsClosedTest` · `McpReplacedWorkerCannotRegisterToolsTest` · `McpToolRegistrySliceIsolationTest`
<!-- /generated -->

#### MC-C3 · Tool resolution
- **Applies to**: a namespaced name in a node's tool list
- **Evaluation**: first matching row, top to bottom

| # | Condition | resolve |
|---|---|---|
| 1 | a native tool has the name | the native definition |
| 2 | the registry has the name | the registry's definition |
| 3 | otherwise | no; the tool silently leaves the node's tool list |

- **Also**: the cached node configs for main, which hold resolve results, are cleared when the registry's set of
  definitions actually changes. A rediscovery with identical content (a poll) leaves them alone.
- **Why**: the next resolve must see new definitions; an unchanged rediscovery has nothing to clear.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentConfigCacheInvalidator` · `McpToolRegistry#rebuild` · `McpToolService#resolveDefinition` · `NodeConfigResolver#resolveToolDefinition`
- **Tests**: `McpRegistryChangeEvictsNodeConfigCacheTest` · `NodeConfigResolverToolDefinitionsTest`
<!-- /generated -->

#### MC-C4 · Tool call
- **Applies to**: a namespaced name and arguments
- **Evaluation**: first matching row, top to bottom

| # | Condition | call | surface |
|---|---|---|---|
| 1 | the tool is not registered | no | yes |
| 2 | its server is disabled **or** deleted at the moment of the call, judged by the stored server row | no | yes |
| 3 | otherwise | yes | yes, if the call fails (MC-I6) |

- **Also**: a call does not change quvi-data's domain state; a side effect on the remote is that tool's (MC-I7).
- **Why**: the registry follows a disable late, so the stored row decides.

<!-- generated: spec-links — do not edit -->
- **Code**: `HttpMcpToolClient#callTool` · `McpToolHandler#execute` · `McpToolService#callTool`
- **Tests**: `McpConsentPropagationTest` · `McpDisabledServerToolsClosedTest`
<!-- /generated -->

#### MC-C5 · The client auth model
- **Applies to**: every connection to an MCP server
- **Rule**:
  - modes: MC-A3.
  - the OAuth path: PRM/AS discovery, authorization-code+PKCE, resource indicator, per-user refresh, consent
    endpoints (`/mcp/oauth/{authorize,callback}`), encrypted grants. A grant per resource owner gives per-user identity.
  - consent: a tool's first call with no grant ends the turn with the auth URL as the answer (an exception to
    MC-I6: no later tool call can recover it, and a URL left in a tool-result lets the model answer without the
    account) — unless several servers are attached and the person has consented to one of them: then the turn goes on
    without the unconsented server and the URL is a warning (AGH-I29); the user authenticates once in a browser; the (user×server) refresh token goes into the user's
    grant with AES-GCM.
  - refresh: one at a time per grant, whatever the number of processes. A call whose turn comes reads the stored grant again and
    refreshes only if it still has to; one whose turn does not come fails, sends nothing and leaves the grant.
  - per-user grants plus audience binding block god-cred escalation. The tiers (separate auth, SSO, silent) are
    ADR 0007 §2-(8).
- **See**: MC-C6, MC-A4, MC-A5
- **Why**: protection sits at the call point and belongs to the person who consented. An authorization server that rotates
  refresh tokens takes one sent twice for a stolen one and revokes the whole grant (ADR xp2ggy).

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultMcpCredentialProvider` · `McpOAuthService` · `McpToolHandler#execute` · `McpUserGrant` · `quvi-data/src/main/java/com/daquv/quvi/service/mcp/oauth/RefreshTurns.java`
- **Tests**: `DefaultMcpCredentialProviderTest` · `McpOAuthConcurrentRefreshTest` · `McpOAuthIdentityIsolationTest` · `McpOAuthRefreshExpiryTest`
<!-- /generated -->

#### MC-C6 · An auth URL's owner comes only from the encrypted state it carries
- **When**: someone opens an auth URL quvi-data surfaced
- **If all**:
  - the URL carries the encrypted state **and** it decrypts
  - the return from the authorization server arrives in the browser that opened that URL
- **Then**: store the grant under the person that state names
- **Otherwise**: refuse. ⛔ Never read the person from the browser session instead.
- **Also**: tying the return to the browser is not identity — the person still comes only from the state.
- **Why**: a session fallback makes any identity left in that browser (a shared account) the grant's owner, so
  one person's consent is stored under another's name. The same happens when someone hands the authorization
  server's address, taken without following it, to a colleague who then consents.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthController#authorize` · `McpOAuthService#completeCallback` · `McpOAuthService#resolveConsentTicket`
- **Tests**: `McpConsentTicketSingleUseIntegrationTest` · `McpOAuthCallbackBrowserBindingTest` · `McpOAuthConsentTicketTest` · `McpOAuthControllerTest` · `McpOAuthIdentityIsolationTest`
<!-- /generated -->


#### MC-C7 · A Webhook definition stands a request only in a sendable shape
- **Applies to**: the definition and Alias of a Webhook request
- **Evaluation**: first matching row, top to bottom

| # | Condition | request |
|---|---|---|
| 1 | name, description, Alias, URL **or** body template is blank | no, refuse |
| 2 | the Alias has a character other than letters, digits, `_`, `-` | no, refuse |
| 3 | the URL is not `https` **or** carries user info | no, refuse |
| 4 | a header name is not an HTTP token, appears twice, **or** is one the transport sets (`Host`, `Content-Length`, `Connection`, `Expect`, `Upgrade`) | no, refuse |
| 5 | a header that marks a credential is not secret (MC-I12) | no, refuse |
| 6 | the body template has an unknown placeholder, **or** filled with sample values it is not one JSON value | no, refuse |
| 7 | another MCP Server or Webhook has the Alias | no, refuse |
| 8 | otherwise | yes |

- **Also**: the method is POST, fixed. The Alias is never derived from the name, since other features pick by it.
  A secret header's value given inside the definition is dropped.
- **Why**: a Webhook that cannot send, or one whose body breaks on some value, would stand "in use" while every
  send fails.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerVersionService#requestRegister` · `McpServerVersionService#requestUpdate` · `WebhookDefinition#normalized` · `WebhookTemplate#requireValid`
- **Tests**: `WebhookTemplateJsonSafetyTest`
<!-- /generated -->

#### MC-C8 · Sending a Webhook
- **Applies to**: one send (MC-I13)
- **Rule**:
  - placeholders: `{{event.name}}`, `{{subscription.id}}`, `{{fired_at}}` (ISO-8601, KST), `{{rows.count}}`,
    `{{rows.json}}` (at most 50 rows; the caller hands rows already masked), `{{notification.subject}}` and
    `{{notification.text}}` (a Notification's subject and text as its caller wrote them, with one line appended after
    the text for the held count and one when the evidence table was cut at its row limit; empty for other callers).
  - for a Notification, `{{event.name}}`, `{{subscription.id}}` and `{{fired_at}}` describe the event that caused it
    when its caller hands one — for MCP Event, the event condition's name, the subscription id and the time of the
    check that fired. A Notification with no event (SendNotification) sends `notification`, an empty id and the
    time of the send.
  - a placeholder inside a JSON string gets its value escaped as string content; outside one, a JSON value (a
    quoted string, a number for `{{rows.count}}`, an array for `{{rows.json}}`). Any value keeps the body JSON.
  - headers: `Content-Type: application/json` unless the definition sets it, then the definition's headers, secret
    ones decrypted at the moment of the send. A secret header with no stored value stops the send.
  - one POST through the egress transport (`egress_transport.md`). Redirects are not followed and nothing is
    retried; the wait for a response is bounded (`quvi.webhook.read-timeout-ms`, default 10 s).
  - the result is success (2xx), the HTTP status, the latency and the error.
  - every send leaves one Audit Log line: what sent it as Actor (AU-I5) — the person only when that person called
    it, otherwise the feature that sent it (MCP Event, Anomaly Watch, an Issue alert),
    never the person whose identity it runs under; `system` when the caller names nothing. Action `webhook.send`,
    target the Alias, allowed when 2xx, and the status or error as reason. Neither the body nor a header value
    reaches the log or the Audit Log.
- **Why**: whether to retry is the calling feature's decision, and only it knows the cost of a duplicate fire. A
  followed redirect would carry a secret header to an address nobody approved. The body carries query values, so
  keeping it would make the log a second copy of them.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressHttpClient#postRaw` · `WebhookChannel#send` · `WebhookSender#send` · `WebhookTemplate#fill`
- **Tests**: `McpEventRecipientSubscriptionTest` · `WebhookSenderPostTest` · `WebhookTemplateJsonSafetyTest`
<!-- /generated -->

#### MC-C9 · Test send
- **Applies to**: a test send of unsaved values being edited, or of the definition in use
- **Rule**:
  - one POST with sample values in place of event and rows; it returns the HTTP status, the latency and the first
    200 characters of the response.
  - a test send of unsaved values uses the secret values typed with them; a blank one uses the stored value only when the
    typed URL equals the URL in use for that Webhook — a pending URL has not been approved yet, so its secrets are
    typed in.
  - a warning is shown while the body template holds `{{rows.json}}`: queried values leave quvi-data to that URL.
- **Why**: stored secrets riding to a URL typed in would send a token to an address that never went
  through approval.

<!-- generated: spec-links — do not edit -->
- **Code**: `WebhookSender#testDraft` · `WebhookSender#testStored`
- **Tests**: `WebhookDraftTestSecretTest`
<!-- /generated -->

#### MC-C10 · A Webhook still picked by its Alias can be deleted, with a warning
- **Applies to**: a delete, a delete request and the approval of a delete request for a Webhook
- **Rule**:
  - the Webhook's detail lists what picks it by its Alias, filled by the features that pick it (today a
    Notification recipient, one entry per Universe).
  - deleting is not blocked by those uses. While there are any, the confirmation of the delete, the delete request and
    its approval says how many there are and that their sends will fail.
  - after the delete a feature that still picks the Alias is refused at send time (MC-I13); a Notification recipient
    records it as a failed send.
- **Why**: the same as deleting an MCP Server, which tells that the nodes using its tools lose them and goes ahead.
  Revoking where quvi-data's data goes must not wait on the owners of every recipient that picked the URL, and a failed send
  is recorded where those owners look, not lost.

<!-- generated: spec-links — do not edit -->
- **Code**: `NotificationWebhookUsages#usagesOf` · `WebhookUsages#of`
- **Tests**: `NotificationWebhookUsagesTest`
<!-- /generated -->

#### MC-C11 · The agent changes MCP Servers and Webhooks only through a person's confirmation
- **Applies to**: the agent reading or changing an MCP Server or a Webhook
- **Rule**:
  - the agent reads the list as the MCP Servers screen shows it with `ReadResources`, and changes it with
    `EditResources`. Its call writes nothing and, but for a check, raises a confirmation card; only the confirmation of a
    person holding the Universe Admin or System Admin role applies it, as that person, on the same core path as the
    screen (UX-I20).
  - the card carries the screen's requests: register, a new MCP Server Version, delete, enable/disable, approve or
    reject the pending MCP Server Version, restore an earlier MCP Server Version, rediscover a server's tools, and send
    a Webhook's test request. Approval holds as on the screen (MC-I9): with approval on, a restore is a request too, and
    the requester cannot approve their own request.
  - the screen's checks store nothing and raise no card (UX-C3): `EditResources` op `test` tests a server's
    connection, reads an unsaved server.json and previews a Webhook body, at once, as the person in the conversation.
    `ReadResources` with a row's identifier gives its version history — each MCP Server Version with the whole
    definition it holds, a Webhook's secret headers by name and mark only — the tools last found on it and, for a
    Webhook, where it is used; the list carries the OAuth callback URL a server's authorization server registers and, on
    an OAuth server's row, how many people connected an account to it. What
    the screen reads, the agent reads with the same tools.
  - the OAuth client secret and a secret header's value are typed by the confirming person. The agent
    only marks that one is to be typed; the value never enters the conversation, the agent's reads or the result it
    gets back (MC-I12).
  - linking a server's tools to an Agent node is node wiring, not part of this card: registering a server widens
    nothing an agent reaches until a person links its tools to a node (MC-I4), by a confirmation card or on
    the Agent screen (UX-A7).
- **Why**: an outside connection changes what agents reach and where quvi-data's data goes, so an agent's change takes the
  same review by a person as the screen's; a secret passed through an agent would sit in the conversation's history.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `McpServersSettingAreaTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### MC-A1 · MCP tools are not stored in the DB; native tools are
- **Applies to**: tool persistence
- **Rule**: native tools persist in the DB; MCP tools live only in the in-memory registry.
- **Why**: the remote is the authority (MC-I1), so no copy is made, deliberately.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpToolRegistry` · `NodeConfigResolver#resolveToolDefinition` · `RemoteMcpServer`
- **Tests**: none
<!-- /generated -->

#### MC-A2 · The STDIO transport is defined but does not work
- **Applies to**: an MCP server whose transport is `STDIO`
- **Rule**: only HTTP works; discover and call on a `STDIO` server surface an explicit error.
- **Why**: a forward-compatible seat for air-gapped local processes, not a defect.

<!-- generated: spec-links — do not edit -->
- **Code**: `HttpMcpToolClient#requireHttp` · `McpTransport` · `RemoteMcpServerService`
- **Tests**: `McpStdioRefreshRefusedExplicitlyTest`
<!-- /generated -->

#### MC-A3 · Auth has two points, NONE | OAUTH, and no shared-secret tier
- **Applies to**: an MCP server's auth mode (a Webhook is MC-A10)
- **Rule**: NONE is no auth (low risk, read-only, dev); OAUTH is a per-user token, and the OAuth client is the
  authority for protected paths. No static bearer, no middle option protected by a shared secret.
- **Why**: a shared secret is a god-cred foot-gun.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultMcpCredentialProvider#authorizationHeader` · `McpAuthMode` · `McpServerJson#parse`
- **Tests**: `DefaultMcpCredentialProviderTest` · `McpServerJsonTest`
<!-- /generated -->

#### MC-A4 · Discovery runs without per-user auth; quvi-data holds no non-user credentials
- **Applies to**: `initialize` and `tools/list`
- **Rule**: they run at the *administrator's moment* (registering, discovering) with no caller identity
  (userId=null) and no Authorization header. quvi-data neither creates nor holds a service (non-user) token such
  as client_credentials. OAUTH auth is only the per-user token on `tools/call`.
- **Why**: it *structurally* removes a userless god-cred leaking into the per-user path: protect at the call
  point, discover without auth. The premise: partner servers offer `initialize`/`tools/list` without auth.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultMcpCredentialProvider#authorizationHeader` · `HttpMcpToolClient#initialize` · `HttpMcpToolClient#rpcWithSession` · `OAuthTokenClient`
- **Tests**: `DefaultMcpCredentialProviderTest`
<!-- /generated -->

#### MC-A5 · `tools/call`'s per-user identity is the authenticated actor, never derived from the config tenant
- **When**: `tools/call` picks a grant
- **Evaluation**: first matching row, top to bottom

| # | Condition | call |
|---|---|---|
| 1 | there is no actor by nature (discovery, the administrator's moment, MC-A4) | yes, with no identity |
| 2 | the server is OAUTH **and** obtaining the actor failed | no: refuse (fail-closed); never substitute a shared or another person's grant |
| 3 | otherwise | yes; on OAUTH, with that actor's grant |

- **Also**: each entry (the console conversation, report) puts the authenticated actor into the agent state
  once; the call point picks the grant by that value only. The identity that resolves configuration derives scope
  (the right key for Semantic Layer and DB lookups), not an authenticated caller. ⛔ Never fold rows 1 and 2 into
  one value: to refusal blocks discovery, to proceeding opens cross-identity. AuthN source: AR-A7's virtual User.
- **Why**: users are isolated only if the grant key is the consenting resource owner; a tenant-derived key lets
  many share one grant (incident: A authenticated, B's question ran with A's token). A workflowId→actor map once
  fixed only the chat path while direct nl2sql still leaked through the tenant, so the actor is a first-class
  value, with no such map (ADR 0007).

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultMcpCredentialProvider#authorizationHeader` · `McpToolService#callTool`
- **Tests**: `DefaultMcpCredentialProviderTest` · `McpDispatchActingUserIncidentTest` · `McpToolServiceActingIdentityTest`
<!-- /generated -->

#### MC-A6 · MCP Server Version does not ride the Semantic Layer's Version axis
- **Applies to**: MCP Server Versions
- **Rule**: they take no Branch and no merge.
- **Why**: an MCP Server is the deployment's outside connection, not a Universe's content; on the axis, merge and
  approval would do one job twice. Like Document Queries (DOC-I9) it is off the axis, but needs approval (MC-I9).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerVersionService`
- **Tests**: none
<!-- /generated -->

#### MC-A7 · MCP Server Version is the MCP Server item of Resources Version
- **Applies to**: an MCP Server's history (`resources_version.md`)
- **Rule**: enable/disable is outside MCP Server Version and takes effect at once, yet Resources Version records
  it. For the OAuth client secret and a Webhook's secret header values only the fact of change is recorded.
- **Why**: it is the MCP Server entry of the deployment's one chain of changes, which keeps no secrets (RV-I2,
  RV-I4).

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService#record` · `McpServerVersionService#setEnabled` · `McpServerVersionService#setOauthClientSecret`
- **Tests**: none
<!-- /generated -->

#### MC-A8 · Approving a delete keeps the server's history
- **Applies to**: an approved delete request
- **Rule**: the server is not revived.
- **Why**: history lives longer than the server (RV-I5).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerVersionService#approve` · `McpServerVersionService#requestDelete` · `ResourcesRestorer`
- **Tests**: none
<!-- /generated -->

#### MC-A9 · A server registered before MCP Server Version existed has none
- **When**: the first request arrives for a server with no MCP Server Version
- **Then**: before keeping the request, record the current shape as an `r1` of unknown origin whose server.json
  name is `local/{alias}`
- **Otherwise**: —
- **Why**: such servers had no name then.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerJson#legacyName` · `McpServerVersionService#baseline` · `McpServerVersionService#logWithBaseline` · `McpServerVersionService#requestUpdate`
- **Tests**: none
<!-- /generated -->


#### MC-A10 · A Webhook may carry fixed headers, a static bearer included
- **Applies to**: a Webhook's headers, against MC-A3
- **Rule**: a Webhook's headers are fixed values set when it is registered; a secret one holds a static credential
  such as a bearer token.
- **Why**: a Webhook target such as a Claude Code Routines fire API authenticates with a static bearer token and
  offers no per-user OAuth. MC-A3 guards against a shared secret letting many users act as one inside a tool call;
  a Webhook acts as quvi-data itself, not for a user, and its risk is bounded: the token goes only to the approved URL
  (MC-I13), the URL and header names pass approval (MC-I9), and the value is encrypted and never shown again
  (MC-I12).

<!-- generated: spec-links — do not edit -->
- **Code**: `WebhookDefinition` · `WebhookSender#send`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

This domain covers only the **MCP client** (consuming outside tools), not:

- **Holding downstream credentials, preventing token pass-through**: credentials (API keys etc.) of the API an MCP
  server wraps are that server's; it calls upstream with a *separate* token. quvi-data neither sees nor forwards them,
  and the server does not pass quvi-data's token through (no confused deputy, an MCP spec MUST). Credentials live
  outside, like policy (ADR 0007 §2-(8)).
- **The MCP server (inbound) direction**: exposing quvi-data as an MCP server, `mcp_server_forward.md`.
- **Implementing tool policy and validation**: limits, authorization and business rules are the outside server's
  (transport-not-policy).
- **What makes a Webhook send**: conditions, subscriptions and retries belong to the features that pick a
  Webhook by Alias. This domain supplies the send (MC-C8) and the "used by" list those features fill.
- **The registry refresh schedule**: periodic rediscovery and retry intervals are operating decisions. This domain
  guarantees only "once at startup, plus refresh on connection change".

## 7. Integration choices (axes a channel picks)

#### MC-M1 · The client behaves the same whichever value a channel picks
- **Applies to**: every integration channel (partner)
- **Rule**: a channel picks values for its environment and records choice and implementation **in its own repo
  and spec**; quvi-data's spec holds nothing channel-specific. quvi-data's client code has no branch per combination;
  the differences come from the partner's AS, IdP and resource server settings. The table is the menu.

| Axis | Choices | quvi-data's part |
|---|---|---|
| **auth mode** | `NONE` \| `OAUTH` (per-user OAuth 2.1) | MC-A3 |
| **AS topology** (OAUTH) | Workspace/Google OIDC as AS \| own AS (Keycloak etc.) \| separate IdP | PRM (RFC 9728) → AS metadata (RFC 8414/OIDC) discovery, or an issuer setting |
| **token form and validation** (partner is the resource server) | JWT (JWKS) \| opaque + introspection (tokeninfo / RFC 7662) | the access token goes as `Bearer` either way; the partner validates |
| **identity friction tier** | separate auth (consent once) \| SSO (quvi login federation) \| silent (admin pre-consent, +token-exchange) | authorization-code+PKCE, refresh; the partner IdP's settings pick separate auth or SSO (ADR 0007 §2-(8)). silent — decide: quvi-data exchanges the person's login token (RFC 8693) / not offered |
| **downstream credentials** (partner side) | server holds its own (e.g. SA+impersonation), **token = identity only** (minimal scope, e.g. `openid email`) \| server exchanges the user's token for its downstream OAuth | **no pass-through** (§6) |
| **ingress** (user → quvi-data) | operator console \| REST API + API Key + `X-Quvi-User-Id` impersonation (partner's webhook or bridge) | out of this domain; `auth_and_roles.md` |

- **Why**: quvi-data offers the menu; recording a choice is the channel spec's job.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultMcpCredentialProvider#authorizationHeader` · `McpOAuthService#startAuthorization` · `OAuthDiscoveryService`
- **Tests**: `DefaultMcpCredentialProviderTest` · `OAuthDiscoveryWellKnownPathTest`
<!-- /generated -->

## Appendix

### Open questions

- **MC-M1 silent tier — offer it, or not?** Silent needs quvi-data to get a grant by exchanging the person's login token
  (RFC 8693) instead of the browser consent. Today no path does: web_quvi neither keeps the IdP token after OIDC login
  nor passes it to quvi-data, and every OAUTH grant comes from the consent (MC-C5). Offering it needs, undecided: whether
  the IdP token may sit in the web_quvi session and cross the seam to quvi-data for a turn, who owns its expiry and
  refresh, what the doors without a login token (REST API + `X-Quvi-User-Id`, operator console) do, and whether the
  exchanged token is stored as the person's grant or used for that turn only.
- **MC-I10 row 3 — two or more `streamable-http` remotes: refuse, or register with the first?** "Refuse": the rule
  says *one* `streamable-http` entry must be there. "Register with the first": the rule refuses only shapes quvi-data
  cannot connect to. Today the code registers with the first and warns.
- **Who approves**: today a Universe Admin or System Admin, not the requester (MC-I9). Whether only a System Admin
  approves, and what a single-operator deployment does, is undecided; such a deployment turns approval off (default
  off).
- **Preview-then-confirm and argument provenance binding for side-effect tools**: adopted by ADR 0007 §2(4)(5), not
  in the client yet. A selected side-effect tool is called on the agent's judgment alone; it passes policy, but
  nothing stops a write unlike the intent (10 million won instead of 1 million). OAuth only resolves per-user
  identity. Shape and timing undecided.
- **When to implement the STDIO client**: when demand for air-gapped local MCP servers actually arrives.
- **Registry freshness, stale even with one instance**: discover runs only at startup and by manual rediscover
  (no periodic run), so a remote's changed tool list is judged by the old one until restart
  or refresh. Periodic rediscovery, and its interval, undecided. ⚠️ **Not the next item**: it is independent of
  instance count and broken *today*; bundling both postpones it in deployments without redundancy.
- **Registry consistency across instances**: the registry is per-instance in memory; how updates synchronize when
  several quvi-data instances (HA) see the same MCP servers is undecided.
