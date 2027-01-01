# Web Integration — Business Intent

> ID prefix: WI
> Related: `auth_and_roles.md` (permission
>   model, roles), `deployment.md` (single-backend routing, deployment modes), `conversation.md`
>   (session/workflow/message persistence), `agent.md` (agent matrix), `trace.md` (workflow trace layer).

## 1. Purpose / Why

quvi-data is exposed outside only through one web_quvi application: the URL set users see, nginx's single-backend routing
and the per-environment deployment modes all settle in web_quvi. There is no iframe embed, admin proxy, dual session or
cross-app SSO bridge.

web_quvi is no longer in this repository's `main`; the release lines still build it. What this spec says of web_quvi
holds for them. It covers the external interface and the entry type a workflow row carries.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| integrated | A deployment with chat enabled: admin UI and chat UI are both exposed. The default. |
| admin-only | A standalone deployment with chat disabled: only admin UI is exposed. |

### Actions

| Action | Meaning |
|---|---|
| expose | Make a path reachable from outside. |
| authenticate | Fill the security context's userId and roles from a request's credentials. |
| relay | web_quvi passes a call to quvi-data and returns quvi-data's answer, judging nothing. |
| stamp | Write a workflow row's entry type at its INSERT. |
| show | Put text where a failure goes out: the failure `text`, the error frame, the error response body. |
| signal | Tell web_quvi by a response field which fixed wording a failure carries, so it can translate it. |

### Deployment & routing

- **web_quvi domain**: the https domain exposed outside; one domain = one web_quvi instance. ⚠️ Not the domain most
  specs mean (a product area, the 'domain spec' of `AGENTS.md`). This file uses both: where it speaks of deployment or
  address it is this https domain; where it speaks of the product (`conversation domain`, domain objects) it is the other.
- **auth channel**: how credentials enter web_quvi; there are six (WI-I5).
- **quvi-data backend**: the quvi-data backend API web_quvi calls. Never exposed (WI-I1).

### Workflow entry type

- **workflow entry type**: the DB column of a workflow row that names the row's entry path (WI-I14), for history
  filtering.

## 3. Invariants

> One number space across three groups: Deployment & Auth (WI-I1–I5), failure wording and workflow entry type (WI-I12,
> WI-I14), unreachable quvi-data (WI-I17).

### [Deployment & Auth]

#### WI-I1 · The quvi-data backend is never exposed outside
- **Applies to**: nginx's external locations
- **Rule**: no external location leads to the quvi-data backend. Users and outside systems reach quvi-data only through web_quvi.
- **Why**: quvi-data is the engine API and carries no authentication, session or UI responsibility. Exposing it
  widens the security surface.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/deploy/nginx/test.conf`
- **Tests**: none
<!-- /generated -->

#### WI-I2 · One web_quvi instance per domain
- **Applies to**: the external topology
- **Rule**: one nginx domain = one web_quvi container. Two instances are never exposed under different paths of one domain.
- **Why**: the outside face of a single application. Two instances would bring back cross-app cookie and session
  complexity.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WI-I3 · The deployment mode is a web_quvi feature flag on one image
- **Applies to**: integrated and admin-only deployments
- **Rule**: both run the same web_quvi image and the same nginx config; the operator sets one environment variable
  differently. There is no second image variant, conf file or docker-compose, and no property-based toggle beside the
  feature flag.
- **Why**: The same binary serves both scenarios, so splitting has no value and
  multiplies operations.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WI-I4 · One cookie, one session
- **Applies to**: a user moving between the admin and chat areas
- **Rule**: no second login; the same cookie authenticates both areas. No dual cookie and no cross-app SSO bridge.
- **Why**: the natural result of one app: simple to operate, consistent for users.

<!-- generated: spec-links — do not edit -->
- **Code**: `SecurityConfig#filterChain`
- **Tests**: none
<!-- /generated -->

#### WI-I5 · Six auth channels
- **Applies to**: every request entering web_quvi
- **Rule**: web_quvi supports six channels in a customer deployment, and no other. They are equal: to authenticate,
  each fills userId and roles the same way, and permission checks are the same role-based ones
  (`auth_and_roles.md`). Roles are role codes and nothing else; a channel that carries none stands the person with
  no role. A channel's own acceptance rule (which accounts it stands at all) belongs to `auth_and_roles.md`.

| Channel | Credential | Result |
|---|---|---|
| trusted front header | identity in headers from the front (reverse proxy, WAF, WAS, gateway) that already authenticated | identity and a session, decided **before** the session check |
| own login | credentials submitted at the login endpoint, or a Signup Code signup that signs the new account in (AR-I10) | a web_quvi session cookie |
| OIDC login | an ID token from the customer's IdP, after the IdP authenticated the person (AR-I8) | a web_quvi session cookie |
| link entry | an account name in a link from the customer's internal screen; it stands only an account with no role (AR-I15) | a web_quvi session cookie |
| SERVICE key | bearer token header plus user identification header, for server-to-server calls with no user cookie (internal proxy, automation) | the identified user |
| SI external integration | a context attribute set by the outside SI system (customer quring), after its own auth token is verified | security context restored, web_quvi session created |

- **Also**:
  - the trusted front header is off by default and is turned on only in deployments whose front always overwrites
    those headers; otherwise anyone claims a role and department with one header. The deployment owns that trust
    basis, not quvi-data. Its roles header (`X-Forwarded-Roles` unless the deployment renames it) carries role codes
    joined by the list separator; unknown codes are dropped, and the header's roles count only for a person quvi-data
    has no account for (AR-I8).
  - SI: AR-I8 owns the shape of the trust and of the attributes (identity, a collection of role codes, Request
    Attributes); the deployment owns the entry filter and the trust basis. quvi-data code has nothing that sets the
    attribute, so the channel is inactive where the deployment provides no filter.
  - a login session saved before sessions carried a roles list is not used: the person signs in again, and quvi-data
    supplies the roles. Standing it with no role would silently cut an operator down to a person with no role.
  - no two-header impersonation: an admin acts with their own permission (AR-C19).
  - the automatic UI check entry is not a channel: it exists only in a process given the probe key, which a shared
    internal test server alone sets, so a customer deployment, leaving the key empty, has no entry (CB-A9). Where it
    exists it opens only an account an Access Admin allowed for it, and a session it opens read-only cannot write
    through any door (AR-I26). Beside it, `/ui-probe-accounts` lists, for the same key holder, exactly the accounts that
    door would open; it asks quvi-data for the candidates with the API key alone (no acting user) and applies the door's own
    judgement before anything is shown.
- **Why**: the trusted header channel also sets up a session. If the session check came first, the first request's
  header values would freeze in the session, and a department change the front sends would never be read.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

### [Failures and workflow entry type]

#### WI-I12 · Agent run failures fail hard, shown as wording for people, never as raw text
- **Applies to**: an exception an agent run throws (auth failure, DB connection failure, a fatal), at every place it
  goes out
- **Evaluation**: first matching row, top to bottom

| # | Condition | show | signal |
|---|---|---|---|
| 1 | the failure carries wording made for people (provider notice, request for user action, request refusal, stop wording) | that wording, as is | — |
| 2 | the failure announces a fixed incident (DB connection failure, inactive DB connection, the LLM response cut off at its output limit) | that incident's wording, in the run's language | `errorCode` names which |
| 3 | otherwise | a generic wording plus an error ID (the run's workflowId, or the request ID when there is none), in the run's language | `errorId`, or the error frame's `code` |

- **Also**: row 3 is a failure with only raw text. These failures are never hidden by catch-and-degrade. The raw text
  stays in trace (generation record, node error) and logs. The run's language is the language of the person who sent
  it (their choice, else the deployment's — UX-I16), and the deployment's when no person sent it. quvi-data writes
  rows 2 and 3 in it, so every caller reads the same sentence; the signal never makes web_quvi rewrite it.
- **Why**: a silent fallback would make error visibility differ between channels. The sentence is written where its
  language is known, so a reworded sentence reaches every channel alike (ADR zz88bg).
  Raw text comes from DB drivers and LLM providers and carries table and column names, SQL errors, upstream responses
  and keys; showing it exposes internals to customers. The error ID links the failure on screen to the operator's trace.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentExceptions#userMessage` · `PersonSentence` · `PersonUiLanguage`
- **Tests**: `DbSourceFailureTest` · `PersonSentenceLanguageTest`
<!-- /generated -->

#### WI-I14 · One turn = one workflowId; the entry type stays as stamped at entry
- **Applies to**: every workflow row and the nodes of its turn
- **Evaluation**: first matching row, top to bottom

| # | Condition | stamp |
|---|---|---|
| 1 | an Eval Case run the agent started — the agent starts none (`eval_infrastructure.md` TI-I96); the type stays on the records it labels | `BOT_TEST` |
| 2 | an Eval run (Eval history and cleanup apply) | `EVAL` |
| 3 | Report | `REPORT` |
| 4 | otherwise | — (this rule stamps nothing) |

- **Also**: the nodes a turn runs itself accumulate under one workflowId; no child workflow is made. The entry site
  stamps at INSERT; later nodes never overwrite it.
- **Why**: a turn's own nodes being one workflow tree is the Trace view's contract. Splitting a turn's own nodes into
  two rows makes the view show only one side. Node names carry node identity, so the row need not split. The
  column replaced inferring the entry type from workflowId prefixes with OR LIKE.

<!-- generated: spec-links — do not edit -->
- **Code**: `WorkflowService#initializeWorkflow` · `WorkflowType`
- **Tests**: `QuviWorkflowServiceTest`
<!-- /generated -->

#### WI-I17 · A failure to reach quvi-data is shown as a wait notice, never as raw text
- **Applies to**: a screen call web_quvi relays to quvi-data that fails before quvi-data answers it
- **Evaluation**: first matching row, top to bottom

| # | Condition | show |
|---|---|---|
| 1 | the HTTP connection to quvi-data is refused or times out | the wait notice |
| 2 | quvi-data, or the hop in front of it, answers `502`, `503` or `504` | the wait notice |
| 3 | otherwise | as WI-I12 decides |

- **Also**: the wait notice is web_quvi's fixed wording in the reading screen's language: the server is not ready yet or
  is unreachable for a moment; try again shortly. The address, socket error and response body go to the log only.
- **See**: WI-I12
- **Why**: quvi-data restarting or still migrating is a wait, not a fault, and raw connection text names internal
  addresses.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

### External URLs & nginx

#### WI-C1 · web_quvi's external URL areas
- **Applies to**: paths under a web_quvi domain
- **Rule**: one external entry (§1) exposes exactly web_quvi's own URL areas and nothing else. The user UI's areas exist only where chat is enabled
  (WI-A1); elsewhere they answer 404 with no framework mapping at all. `/` is answered in both modes: the user
  UI's home when chat is enabled (WI-A3), the admin-only landing when it is not.
- **Why**: one external entry is one set of paths. Written out in two specs, the set drifts silently: an area added to
  one list reads as unexposed in the other.

<!-- generated: spec-links — do not edit -->
- **Code**: `SecurityConfig` · `WebMvcConfig`
- **Tests**: none
<!-- /generated -->

#### WI-C2 · nginx forwards every path to one backend
- **Applies to**: every path of a domain
- **Rule**: all of them go to the single web_quvi backend. nginx holds no routing logic, no admin/chat split and no
  static-asset handler; web_quvi handles all of it.
- **Why**: one external entry (§1) puts routing in web_quvi; routing in nginx would be a second place to keep in step.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/deploy/nginx/q-play.conf`
- **Tests**: none
<!-- /generated -->

### admin Trace view — per session

#### WI-C13 · The Trace view drills down by session
- **Applies to**: the admin screen named Trace (ADR 0137)
- **Rule**:
  - the screen people read and the agent's `GetWorkflowTrace` call the same four layers by the same names. `trace.md`
    gives "history" to what users are shown and "observability" to operator debugging; this screen is the latter.
  - quvi-data is the single owner of session, workflow and message, so the view drills down by session. An operator never
    enters another user's context (AR-C19), so there is no user-list step; operators filter the list by userId.
  - `/admin/trace`: the list. It lists by utterance (workflow) or by session, **utterance by default**;
    which Universes it covers is TR-I16's. Both units exist because a workflow with no session context never
    shows in the session list.
  - `/admin/trace/sessions/{sessionId}`: session detail (its workflows and message trace)
  - `/admin/trace/workflows/{workflowId}`: workflow detail (node, generation, log)
  - a VOC Issue's Trace link goes to that turn's workflow detail, and the detail's VOC marker back to the VOC Issue
    (VOC-I13)
- **Why**: the natural unit of a conversation is the session, and a VOC traces its context through its turn. A
  workflowId binds the nodes a turn runs itself, so one level of workflow detail shows that turn's trace (WI-I14).

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceReadService`
- **Tests**: none
<!-- /generated -->

#### WI-C14 · Old Trace addresses are not kept
- **Applies to**: earlier addresses of the Trace surface
- **Rule**: no redirect is left for them.
- **Why**: the surface's only consumers are screens and links inside this repository, so there is no outside contract
  to keep (UX-I3's contrapositive: what was never offered has no contract to withdraw). A redirect keeps the old name
  alive in code, read by the next maintainer as a name still in use.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WI-C15 · quvi-data owns the Trace data and its reading
- **Applies to**: the data of the three Trace tiers
- **Rule**: all of it is quvi-data's; the admin part brings it to the surface. **quvi-data owns the reading of the
  trace.** The agent and the screen receiving one reading in different shapes is normal: the agent gets a compressed
  copy of the key steps, the screen the full expansion with large text fetched later. One judgment is required, not one
  representation.
- **Why**: the agent reads the same trace by tool (TUI-I1). If admin reassembled it on its side, the
  history people see and the one agents read would split.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetWorkflowTraceHandler`
- **Tests**: `MaskedAttemptKeepsReceivedItemTest` · `TraceReadingTest`
<!-- /generated -->

## 5. Intended asymmetries

#### WI-A1 · admin UI is always exposed; chat UI only when chat is enabled
- **Applies to**: integrated and admin-only deployments
- **Rule**: admin UI is exposed in every deployment, chat UI only where chat is enabled.
- **Why**: admin is the operating tool every deployment needs; chat is the general user entry, which a B2B operator may
  toggle.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### WI-A3 · An integrated deployment opens on the user UI
- **Applies to**: entering an integrated deployment's domain root
- **Rule**: the user UI opens on the person's default report, and the person can chat from there.
  admin UI is reached by its explicit path.
- **Why**: chat is the general user entry (WI-A1); admin is an operating tool its users reach on purpose.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **web_quvi's internal structure** (admin part / chat part split, the feature flag mechanism, conditional schema
  migration, session model details).
- **Persistence of thread, turn and message**: `conversation.md`. quvi-data owns it (CV-I8); only turning messages into
  screen representation is web_quvi's. Invariants of entity lifecycle, status transition and the workflow model
  belong to the conversation domain.
- **nginx settings of a standalone deployment**: when web_quvi alone is exposed in a B2B environment, `deployment.md`.
- **Node prompt content and model choice**: the Agent domain (`agent.md`); admin manages them by node wiring.
- **Authentication and permission** (which role may call what): `auth_and_roles.md`.
- **Response body of a chat URL in a chat-disabled deployment**: 404 is guaranteed. JSON or HTML body and
  whether to redirect are operating decisions.
- **nginx WAF, DoS protection, TLS policy**: security hygiene. This spec covers routing intent only.
- **SI entry filter and trust basis**: the deployment's (AR-I8). A given SI quring's concrete filter is that
  deployment's concern.

## Appendix

### Open questions

- **integrated deployment's default landing**: the user UI is the default (`/` renders the person's
  default report directly). If deployments where admin users weigh heavily appear, a toggle env may be needed.
