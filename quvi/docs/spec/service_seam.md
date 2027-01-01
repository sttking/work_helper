# Service Seam — Business Intent

> ID prefix: SS
> Related: `../../README.md` §"남의 infra 를 가정하지 않는다" (why this premise pays; canonical product philosophy),
>   ADR `0007` · `0048` · `0062` · `0004`, `mcp_server_forward.md` (per-channel
>   contracts), `web_integration.md`

## 1. Purpose / Why

quvi-data exposes **one operation through several channels**: the admin web screens and MCP for
outside frontier agents. Logic kept per channel makes the operation behave differently per channel, and the
canonical answer to "what is right" disappears. Answering a customer's "can the web do X" by whether a dedicated
screen exists underrates the product for the same reason. The product also **deploys inside the customer's
network**: seams cross edge equipment we cannot choose (reverse proxy, WAF, L7 switch), and the customer decides what
passes. Like the vendor-neutral DB, *we do not set the deployment environment*. This spec settles **where logic
lives, once**, and **what the seams speak**.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| own | Hold an operation's judgment (validation, transformation, branching) and side effects. |
| delegate | Call core's surface for the operation, adding no judgment. |
| expose | Open an operation as an MCP tool on the agent axis. |
| relay | Return core's answer with its meaning and success or failure verdict unchanged. |
| pass | A machine check accepts the change. |
| fail | A machine check rejects the change before deployment. |
| report | List a call a static check could not read as unread, not as passed. |
| show | Put a sentence where the caller reads it: an error body, an MCP tool result or a screen. |
| adopt | Take a request ID another hop sent as this request's own. |
| rename | Change a path's or field's name on every side that reads it, in one change. |
| keep | Leave a name as it is; a new name is added beside it, never in its place. |

### Other terms

- **seam**: an HTTP boundary between processes or layers. The product has two: browser ↔ web entry layer, and web
  entry layer ↔ core. Data processing once in a separate process (SQL parsing, structure judgment, document parsing,
  structured loading) runs inside core and makes no seam.
- **core**: the central service owning the Semantic Layer, the Document Index and the MCP
  server; quvi-data, whose compose service is `quvi` in a deployment. It has no UI of its own and is every channel's endpoint; the screens it carries for a tool are its MCP surface's resources (MSF-SC13).
- **web entry layer**: the only service a browser attaches to, serving admin and user chat screens; `web_quvi` in a
  deployment that runs a release with it.
- **shared operation**: one operation two or more channels perform (settings, users, DB Source, Semantic Layer
  editing, Eval Case editing, …).
- **human axis / agent axis**: the two operator channels, browser (human) and MCP (agent).
- **action suffix**: a marker at a path's end naming the kind of mutation.

## 3. Invariants

#### SS-I1 · A shared operation's logic lives once, in core
- **Applies to**: every shared operation, whether a web screen or MCP performs it
- **Rule**: core alone owns it.
- **Why**: copies per channel diverge and none stays canonical. A channel is a surface, not the owner of meaning.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerToolService`
- **Tests**: none
<!-- /generated -->

#### SS-I2 · The web entry layer does not redefine a shared operation
- **Applies to**: a shared operation core provides, performed through the web entry layer
- **Rule**:
  - the web entry layer delegates it, adding no validation, transformation or branching. **Being a proxy is not the
    goal**; not reimplementing is, and the proxy shape follows
  - in substance this means not reaching product state by its own path: it never attaches to the canonical store
    (DL-I13) and reaches it only through one core surface. Reimplementation needs no copied logic: a screen that
    reads the same data itself and interprets it by its own standard answers differently from core without calling it
  - so "can the web do X" is decided by **whether core provides X**, not by a dedicated screen. Where X's screen goes
    is a separate decision (UX-I2)
- **Why**: web's own judgment makes two copies and breaks SS-I1; ceasing to be a proxy is the symptom, not the cause.
  The path is closed because of judging cost: "is this logic duplicated" is asked per operation, again as features
  grow, and holds only while people remember; "does it reach by its own path" is answered once and the structure
  enforces it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SS-I3 · Human-axis operations are not exposed on the agent axis
- **When**: deciding whether to expose an operation
- **If all**:
  - it needs the operating party's judgment, as settings, credentials, DB Source, Branch and approval do
- **Then**: do not expose it
- **Otherwise**: this rule does not decide (the tool list is `mcp_server_forward.md`'s)
- **Why**: the outside model judges; the tool inside is a hand. A hand holding the organization's approval rights
  makes irreversible operations happen without a person's confirmation.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchWriteTools` · `McpDataEndpointCatalog` · `McpServerPromptService` · `McpServerToolService`
- **Tests**: `McpServerBoundaryTest`
<!-- /generated -->

#### SS-I4 · Every seam uses only GET and POST
- **Applies to**: every request on every seam
- **Rule**: a read is GET; create, update and delete are POST. No other method is used.
- **Why**: deployments exist whose edge passes only GET and POST. **Passing deployment** beats REST semantics: one
  method can block deployment to that whole customer.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController`
- **Tests**: none
<!-- /generated -->

#### SS-I5 · Delete is a uniform action suffix
- **Applies to**: every mutation path
- **Rule**: an update is POST to the resource path itself; a delete is POST to that path plus the delete action
  suffix, with no exception.
- **Why**: under SS-I4 both are POST, so the path must split them, and the bare path is update's. One exception makes
  every caller check the notation per resource, so uniformity is the contract.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalExecutionController#deleteEvalCases` · `QueryGuardPoolController#deleteBulk`
- **Tests**: `HttpMethodPolicyTest`
<!-- /generated -->

#### SS-I6 · The build enforces the method constraint
- **When**: an entry point is added on a seam
- **If all**:
  - it accepts a method other than GET or POST
- **Then**: fail (the build fails)
- **Otherwise**: pass
- **Why**: deployability missed in review surfaces only at the customer; a product shipped where we cannot observe
  must be verified before deployment.

<!-- generated: spec-links — do not edit -->
- **Code**: `.github/workflows/pr-check.yml`
- **Tests**: `HttpMethodPolicyTest`
<!-- /generated -->

#### SS-I8 · A failure shown to a person carries an error ID that finds its log lines
- **Applies to**: every error body a server returns on either seam, and the error page
- **Rule**:
  - the error ID is the turn's workflowId inside an agent run, otherwise the request's ID (the one its log lines
    carry); outside any request the server makes one on the spot and writes it on the log line
    it leaves
  - every error body carries it as `errorId`; the response header
    `X-Request-Id` carries the request's ID; the error page shows it
  - a server error (5xx) also ends its sentence with the ID, in the reading screen's language. A request refusal
    (4xx) leaves its sentence alone
- **See**: WI-I12
- **Why**: a wording alone cannot be tied to a log line, so "it did not work a moment ago" ends in guessing by time.
  One ID links the failure on screen to the operator's log. A refusal is something the person fixes, so an ID in its
  sentence is noise.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentExceptions#currentReferenceId` · `ErrorResponse` · `GlobalExceptionHandler#body` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxy.java` · `quvi-web/src/main/java/com/daquv/quviweb/requestid/ErrorIdErrorAttributes.java` · `quvi-web/src/main/java/com/daquv/quviweb/requestid/RequestIdFilter.java`
- **Tests**: `AutoRefreshFailureReasonCarriesErrorIdTest` · `ErrorBodiesOutsideTheHandlersCarryErrorIdTest` · `GlobalExceptionHandlerTest` · `McpForwardErrorEnvelopesCarryErrorIdTest` · `McpOAuthServerRefusalsCarryErrorIdTest`
<!-- /generated -->

#### SS-I9 · A failure answers with the incident's wording, never the exception's raw text
- **Applies to**: every failure a server answers outside an agent run (WI-I12 owns the agent run's): an error body on
  either seam, an MCP tool error result, an error field or page on a screen
- **Evaluation**: first matching row, top to bottom

| # | Condition | show |
|---|---|---|
| 1 | the failure is a refusal the caller can act on: a request refusal (4xx), an invalid argument, a request for user action, an LLM provider notice | that sentence, as is |
| 2 | otherwise | the incident's fixed wording plus the error ID (SS-I8); the raw text goes only to the error log line carrying that ID |

- **See**: SS-A4 · WI-I12
- **Why**: the raw text of a server error is a DB driver's, a proxy's or the code's own (table and column names, SQL,
  internal addresses, file paths). Core's body reaches MCP clients and other direct callers as is, not only the web
  entry layer, so hiding it at the web entry layer alone leaves it exposed. The error ID keeps it one grep away for
  the operator.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentExceptions#userMessage` · `GlobalExceptionHandler#handleBusinessException` · `GlobalExceptionHandler#serverErrorNotice` · `GoldSqlRunCheck#run` · `McpOAuthController#callback` · `McpToolSupport#errorText` · `SchemaSyncService`
- **Tests**: `AGoldSqlRunShowsOnlyTheDbsRefusalTest` · `ASuggestionCardFailureIsAServerIncidentTest` · `ATrialRunShowsOnlyTheDbsRefusalTest` · `CodeMappingCollectionFailureWordingTest` · `ColumnProfileCollectionFailureWordingTest` · `DbBrowseProductStatementFailureTest` · `DocumentQueryReadFailureWordingTest` · `DocumentQueryUnexpectedFailureWordingTest` · `DriftReadFailureReasonHidesRawTextTest` · `EvalReferenceFailureWordingTest` · `GlobalExceptionHandlerTest` · `ImportColumnReadFailureHidesRawTextTest` · `McpDataEndpointServiceTest` · `McpDataResponseToolTest` · `McpEventCheckFailureHidesRawTextTest` · `McpNotificationToolServiceTest` · `McpPersonDecisionFailureWordingTest` · `McpServerBranchPromptTest` · `NotificationConditionCheckFailureHidesRawTextTest` · `PipelineObjectDropFailureWordingTest` · `PipelinePreviewFailureWordingTest` · `PipelineRunFailureReasonHidesRawTextTest` · `PoolResyncFailureReasonHidesRawTextTest` · `QueryGuardCycleInProgressRefusalTest` · `QueryGuardScheduleFailureHidesRawTextTest` · `SlValidationAnalysisFailureWordingTest`
<!-- /generated -->

#### SS-I10 · One request carries one request ID across both apps' logs and the Audit Log
- **Applies to**: the request ID of a request to either app, including each call to core the web entry layer makes
  while serving one
- **Evaluation**: first matching row, top to bottom

| # | Condition | adopt |
|---|---|---|
| 1 | core serves a call the web entry layer delegated (authenticated by API key) that forwards a request ID shaped like one | the forwarded ID |
| 2 | the reverse proxy in front sent an `X-Request-Id` shaped like a request ID | that ID |
| 3 | otherwise | nothing; the app makes one |

- **Also**:
  - the web entry layer's log lines, its response header and every delegated call it makes while serving the request
    carry its ID; core's log lines, its response header and the Audit Log line carry core's. For a delegated call the
    two are one value
  - core starts its log lines before it knows the caller, so a line written before authentication (a refused key)
    carries the ID rows 2–3 gave; row 1 takes over once the caller is known
  - a call made off the request thread (a reactive chain) has no request to read an ID from, so it forwards one
    only when its caller took the origin on the request thread (the turn's request) and carried it
    along; otherwise it forwards none, and core falls to rows 2–3
  - the web entry layer reads `X-Request-Id` only when its direct peer is a trusted proxy, and the proxy sets the header
    itself, so a value the caller wrote never reaches it; any other peer gets an ID the app makes
  - a shaped ID is 1–64 letters, digits, `.`, `_` or `-`, the same in both apps, so neither drops the other's ID
- **See**: AU-C7 · SS-I8
- **Why**: with an ID per app, and a third on the Audit Log line, the error ID a person reports matched one app's log
  at most, and an Audit Log line matched neither. The ID lands verbatim on log lines, so a value not shaped like an ID
  could forge a line; and trusting a forwarded ID from any caller would let it write another request's ID into logs
  and the record, so it takes the same trust as the identity header.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditOrigin#of` · `AuditOrigin#requestIdOf` · `MdcFilter#adoptTrusted` · `QuviAuthenticationFilter` · `quvi-web/src/main/java/com/daquv/quviweb/requestid/RequestIdFilter.java`
- **Tests**: `OneRequestIdPerRequestTest`
<!-- /generated -->

## 4. Contracts

#### SS-C1 · A shared operation means the same through every channel
- **Applies to**: a caller of a shared operation
- **Rule**: through any channel it gets the same meaning and side effects; the result does not depend on the channel.
- **Why**: SS-I1 as the caller sees it.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerToolService`
- **Tests**: none
<!-- /generated -->

#### SS-C2 · A read has no side effects
- **Applies to**: a read (GET, SS-I4)
- **Rule**: it changes nothing.
- **Why**: SS-I4 puts every mutation on POST; a GET that changed state would be a mutation its method hides.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SS-C3 · The web entry layer relays core's answer to a shared operation
- **Applies to**: the web entry layer's response to a shared operation
- **Rule**: it relays core's answer and never changes the success or failure verdict.
- **Why**: a changed verdict is a second judgment of the operation (SS-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SS-C4 · Only a name outside code reads is kept
- **Applies to**: a path, or a field of its request or response, whose name a change would alter
- **Evaluation**: first matching row, top to bottom

| # | Condition | rename |
|---|---|---|
| 1 | an MCP client reads it: an MCP path, tool name, tool parameter or result field | no: keep |
| 2 | an outside system calls it or holds it as a link: the approval decision callback, sign-in callbacks an IdP holds, links sent out (result files, Notification response), health and version probes | no: keep |
| 3 | otherwise | yes |

- **Also**: row 3 takes every core path and field, and a web entry layer path only this build's screens call.
- **Also**: row 1 is the default. A name the product itself retires (a vocabulary rename the CTO decided, e.g. #10905) is
  renamed anyway and the former name stays readable — a tool's `formerNames`, a parameter's `@JsonAlias` — so a client that
  still sends it keeps working.
- **See**: WI-I1 (core is never exposed)
- **Why**: core's only caller is the web entry layer, built from the same repository, so its paths are a contract
  between two modules this repository changes together, not an external API. Keeping a core name for an imagined
  outside caller left retired vocabulary in code. A rename changes both modules, so the tag rebuilds both and a site
  updating to it takes both.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### SS-A1 · A chat-only operation's data still goes through core's surface
- **Applies to**: an operation only the user chat screens perform
- **Rule**: no other channel performs it, so it is not shared (SS-I1) and the web entry layer owns that screen logic.
  Its data is read and written through a surface core provides, never directly.
- **Why**: the web entry layer does not attach to the canonical store, for chat-only data too.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatMessageService`
- **Tests**: none
<!-- /generated -->

#### SS-A3 · A web screen's own composition is not a proxy
- **Applies to**: what only a web screen has: which of core's answers it shows, and how it lays them out, combines
  and words them for the person
- **Rule**:
  - the web entry layer owns it directly; SS-I2 binds shared operations only
  - a judgment or side effect behind a screen is an operation, not composition: the approval flow and Eval Case
    editing are core's, and the screen delegates them (SS-I2)
- **Why**: no other channel draws the screen, so no second copy can diverge. An operation behind a screen does not stay
  the screen's: Eval Case suggestion cards edit Eval Cases through the same operation as the screen, so a
  copy in the web entry layer would be the second copy SS-I1 forbids.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCrudService#updateEvalCase` · `McpServerVersionService#approve`
- **Tests**: none
<!-- /generated -->

#### SS-A4 · Some answers keep the raw text on purpose
- **Applies to**: the database's refusal of a statement a person wrote (SQL editor, report query), the per-attempt
  SQL errors on the Trace detail screen, and operator tool errors
- **Rule**: they keep the raw text; SS-I9 row 2 does not bind them.
- **Why**: the database's refusal reason is the only clue for fixing a statement the person wrote and can see. The
  Trace detail screen and the operator tools are operator surfaces whose job is diagnosing the failure, and their readers
  already see the trace the raw text lives in.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportService` · `SqlExecutor`
- **Tests**: `ReportQueryCheckFailureWordingTest`
<!-- /generated -->

## 6. Out of scope

- **Per-channel auth and roles**: who reaches which channel is `auth_and_roles.md`'s.
- **Tools exposed over MCP, list and meaning**: `mcp_server_forward.md`'s. This spec sets only what is *not* exposed
  (SS-I3).
- **Outbound call transport and TLS**: `egress_transport.md`'s. This spec's seams are internal.
- **Edge equipment configuration**: reverse proxy settings belong to deployment documents.
- **Login and sign-up screen messages**: the sign-in path's, `auth_and_roles.md`.
