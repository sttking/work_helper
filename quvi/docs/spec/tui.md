# Operator channels — Business Intent

> ID prefix: TUI
> Related: `mcp_server_forward.md` (the operator tools the MCP channel exposes) ·
>   ADR [0104](../adr/0104-web-quvi-is-the-browser-channel-entry.md) (that boundary widened to the data path) ·
>   `auth_and_roles.md` (per-channel authentication and threat model; mirror of TUI-I2) ·
>   `mcp_server_forward.md` (the agent-axis channel, which takes only the access token) ·
>   `ui_ux.md` (which capability goes out through which window).

## 1. Purpose / Why

quvi is operated through two channels. The **web admin UI** (web_quvi's admin part) edits and runs the Semantic Layer
graph, Agents, settings and tests: visual work, many operators at once, separated permissions. The **MCP channel** is
the agent axis, where an outside frontier model consumes the BOT tool catalog; the human axis (settings, credentials,
DB Source, Branch, approvals) is never exposed as MCP tools (SS-I3, MSF-I9). The boundary between the two axes is the
first gate of channel placement; within the human axis, `ui_ux.md` decides which window a capability goes out through.
This spec owns only what the operator channels share: that quvi-data core is the common backend of every client
(TUI-I1); per-channel authentication (TUI-I2, TUI-C2); which admin functions quvi-data core owns and which the admin part
keeps (TUI-I4); HTTP-only operator channels (TUI-I5); how an owner's assets and an operator's lists relate (TUI-I6-S);
and the windows where custom context and settings are edited (TUI-C12 to TUI-C16).

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| authenticate | Establish the person behind a channel; the authenticated subject is that operator, never an API Key's owner. |
| re-issue | On the internal hop, turn the web_quvi session into an internal key carrying the same operator. |
| delegate | The admin part calls quvi-data through the quvi-data API surface instead of doing the work itself. |
| confirm | Before a large action, show what will happen and to how many targets. |
| reject | Refuse a registration or request. |
| edit | Change a custom context item's content or settings. |

### Other terms

- **operator channel**: a path by which a signed-in person operates quvi: the web admin UI, or an MCP client on the agent
  axis.
- **delegated authentication**: a calling system presents an API Key (checked as AR-C17) and names the acting user in
  `X-Quvi-User-Id` on every call (AR-C18). REST calls take it, which is how the internal hop re-issues the web_quvi
  session's operator. The MCP channel never takes it: its only identity is the access token a person consented to.
- **client multiplicity**: quvi-data core is the common backend of the operator tools (= the MCP surface) and the web admin UI
  (TUI-I1).
- **shared admin function**: an admin function exposed on two or more of those clients.
- **web-only admin metadata**: admin metadata meaningful only to the web UI, e.g. syncing the web-side user mirror
  (TUI-I4). Eval Case management is not one: it is a shared admin function (TUI-I1).
- **web admin UI**: web_quvi's admin part; it delegates the writes of shared admin functions and performs only web-only
  metadata itself.

## 3. Invariants

#### TUI-I1 · quvi-data core is the common backend of every client (client multiplicity)
- **Applies to**: any admin function that both the operator tools (= MCP surface) and the web admin UI can call
- **Rule**:
  - its business logic exists in one place only, quvi-data's service layer. That includes reads that assemble several
    sources or interpret what a record means (reading run history is one): assembling what a read means is itself
    business logic.
  - delegation is a consequence of this rule, not the principle: the goal is not that the web admin is a proxy but that
    nothing quvi-data has is built again. The ban covers the data path too: the web admin reaches product state only through
    the one quvi-data surface, never by a path of its own (DL-I13). With one path there is nowhere for readings to
    diverge, so no op needs asking "is this two copies?".
- **Why**: since quvi-data backs the operator tools, MCP and the web admin, logic kept in two places is right for only one
  client; the ground is client multiplicity, not process separation. Covering logic but opening data access as an efficiency
  exception lets that exception leak into readings, and the same record reads differently per channel.

<!-- generated: spec-links — do not edit -->
- **Code**: `SuggestionApplyService`
- **Tests**: none
<!-- /generated -->

#### TUI-I2 · No operator channel admits anyone without an identity
- **Applies to**: every command on an operator channel
- **Evaluation**: first matching row, top to bottom

| # | Condition | authenticate |
|---|---|---|
| 1 | web admin | the web_quvi session (the logged-in operator) is the authority; the internal hop re-issues it, and quvi-data sets that session's operator as the subject (TUI-C2) |
| 2 | MCP (a direct client with no upstream authenticator) | the access token a person consented to, carried on every call (`mcp_server_forward.md` §8b) |
| 3 | otherwise | none: scheduled jobs and external systems never enter an operator channel |

- **Also**: in every row the subject is the operator, never the API Key's owner (a key has no user binding; details
  AR-I3, AR-C17). Every command runs with that operator's own permissions.
- **Why**: an operator channel exists for a person acting at once, the opposite of delegating to an external system
  (impersonation by API Key alone). Entry on credentials alone blurs "which operator did this" and defeats audit and
  error tracing. Mechanisms differ only because of the upstream authenticator (web_quvi has already authenticated the
  person; on MCP nobody has); the required result, a settled human identity, is the same.

<!-- generated: spec-links — do not edit -->
- **Code**: `ApiKeyAuthenticationStrategy#authenticate` · `McpOAuthAuthenticationStrategy#authenticate`
- **Tests**: none
<!-- /generated -->

#### TUI-I4 · Web-only admin metadata stays in the admin part
- **Applies to**: web-only admin metadata (syncing the web-side user mirror, …)
- **Rule**: it is not exposed to the operator tools or MCP, and client multiplicity does not apply to it. web_quvi handles
  it on its own responsibility and quvi-data core does not take it in; that handling still never attaches to the canonical
  store. What this means for where the op's logic lives is decide: web_quvi owns the logic and reaches
  storage only through the quvi-data surface / quvi-data holds the logic too and web_quvi only assembles the screen.
- **Why**: client multiplicity binds only where there are two or more clients. With web_quvi the only client, a single
  owner is natural; pulling it into quvi-data would make quvi-data know an unrelated web ritual domain, expose meaningless operator
  tools, and blur quvi-data's domain vocabulary.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### TUI-I5 · Operator channels enter over HTTP only: no extra artifact, no extra build stage
- **Applies to**: every operator channel (web admin and MCP)
- **Rule**: both enter through quvi-data's HTTP surface and create no deliverable outside quvi-data's single image (the web
  admin client is web assets web_quvi serves; the MCP client is a tool on a worker machine outside the customer). No
  separate client process attached to the container, no OS socket, no dedicated build stage.
- **Why**: quvi-data ships as an air-gapped container and the customer VM may have no Java, so artifacts cannot be shipped
  separately.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/Dockerfile`
- **Tests**: none
<!-- /generated -->

#### TUI-I6-S · An owner's asset has the owner's window; an operator also sees every owner's items
- **Applies to**: assets a person owns (custom context, a report's auto-refresh) and the operator surfaces over them
- **Rule**:
  - **the one test for widening a person's surface is "is it an asset the person owns".** An asset that spans the
    deployment (prompt, tool, source credentials) is operations, so an operator's. Knobs on deployment load are the
    same: a report's refresh interval is the owner's, but its lower bound and concurrency are source policy, so an
    operator's.
  - **the reverse is asymmetric**: even on an owner surface, an operator sees every owner's items (the list of reports whose
    auto-refresh can be changed). The owner turns auto-refresh on, but its background SQL lands on someone's operational
    DB; if an operator cannot stop each one, no handle is left. Deployment settings carry only a load cap, never a toggle
    that turns the feature off (if nobody turned it on, nothing runs, so there is nothing to turn off).
  - **which window is the person's is decided per asset, not by role.** For report auto-refresh the primary window is the
    owner's own, on the report they have open; separately, a **list across all owners** stands in the operator's
    settings, where an operator sees others' reports. Both use the same policy, the same caps and the same cron assembly
    (refresh schedule and policy storage have one source).
- **Why**: the owner's window is always "my report, open now", so it cannot be where an operator scans and stops others'.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `ReportAutoRefreshOperatorListTest` · `ReportAutoRefreshSettingAreaTest`
<!-- /generated -->

## 4. Contracts

#### TUI-C2 · Per-channel authentication
- **Applies to**: authentication on the web admin and MCP channels (detailed rules: AR-C17)
- **Rule**:
  - **web admin**: web_quvi session authentication (the same mechanism as the web login) is the authority on the person;
    the internal hop re-issues that identity and quvi-data sets it as the subject.
  - **MCP**: a direct client with no upstream authenticator, so the identity is the **access token a person consented to**
    (`mcp_server_forward.md` §8b): it is carried on every call, and the supplier boundary is the deployment's license, per
    deployment rather than per request (the channel table of `auth_and_roles.md`). No API Key and no per-person
    password is asked on this path.
  - on either channel, success makes the **operator** the subject, never the API Key's owner.
- **Why**: TUI-I2 fixes the result; this card fixes each channel's mechanism.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy#authenticate` · `McpServerController`
- **Tests**: none
<!-- /generated -->

#### TUI-C12 · Custom context sits in the same window as prompts
- **Applies to**: where operators see and edit custom context (Memory, Skill)
- **Rule**: it is edited in the same window where prompts, tools and response formats are edited (ADR ox6byw), and
  the operator context tools carry it as types alongside prompts, tools and formats (ACC-C6). This is the operator's
  place; a person's own is edited on quring (ACC-A9).
- **Why**: these are text loaded into node prompts per query, part of the prompt living in the DB (universe ownership
  hides nothing: "prompt fragments kept in the DB, switched on and off"). If prompts and these are seen in different
  places, the operator can see the full text a node receives on no screen. The ground is not change frequency (low
  frequency alone is no reason to remove the web): it is that window identity, and that the agent manages this text.
  An agent that edits prompts and tools but cannot see or fix the custom context loaded into its own prompt
  leaves an input it cannot explain when asked "why did you do this".

<!-- generated: spec-links — do not edit -->
- **Code**: `ListContextHandler`
- **Tests**: none
<!-- /generated -->

#### TUI-C13 · Custom context entry asks for no agent type; targets are item values
- **Applies to**: operators entering custom context for editing
- **Rule**: unlike the other kinds of context, entry does not pick the agent type. What is entered is always the
  Universe's: a person's items are edited on quring (ACC-A9). Agent types and loading nodes are not entry steps that filter the list but
  **values of the item**: registration picks the agent, then that agent's nodes (one or more; empty is rejected), and
  editing the item edits them (ACC-I7, ACC-I7b). The asymmetry is intended and the implementation absorbs it.
- **Why**: which agent and nodes an item loads into is a fact of the item, so filtering the list by it would hide an item
  from whoever looks under another agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextEditController#createCustomContext` · `ContextEditController#customContextNodes`
- **Tests**: none
<!-- /generated -->

#### TUI-C14 · Custom context follows the prompt's Version discipline; the screen shows the scope
- **When**: an operator changes a custom context item
- **If all**:
  - the item is universe-owned
- **Then**: edit it on a Branch, and the change reaches operation by merge: body, application condition, on/off, add,
  delete, name, and the agent types and nodes, which are Version wiring (ACC-I14, ACC-I7b)
- **Otherwise**: the item is personally owned and is not edited here (ACC-A9)
- **Also**:
  - the Version axis is the same for every kind: custom context takes the prompt's Branch discipline.
  - **turning a Memory on is choosing**: within a scope a node has one Memory, so turning one on turns off the one
    loaded on the same node, and the screen says which went off. Skills turn on and off one by one (ACC-I7c).
  - the screen always shows which scope is current.
- **Why**: without the scope shown, "I thought I was on the Branch, and operation changed" happens, with no point to
  revert to.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextEditController#updateCustomContextScope` · `CustomContextScopes#set` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `AgentWiringOnVersionAxisTest` · `MemoryIsOnePerScopeTest`
<!-- /generated -->

#### TUI-C15 · A setting's window also hosts the action that applies it now
- **Applies to**: actions tied to a setting (running the check cycle now, …)
- **Rule**: they go out through the same window as the setting they apply, not as a surface of their own (ADR
  `../adr/0072`). They run **while the operator waits, reporting a result per item**. A large action first confirms what
  will happen and to how many targets.
- **Why**: it is an action, not a setting, and running it where the setting is edited is one task; a surface per
  action only grows the catalog. Run in the background, the result is unseen, and the operator runs it again.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### TUI-C16 · Global eval settings have one write window
- **Applies to**: Eval settings
- **Rule**:
  - global eval settings are persisted in the settings store and edited only on the Eval screen (ADR 2ojq4f); a second
    write window would draw unset values differently (TI-I62).
  - per-test eval settings (per Eval Case) stay with the Eval Case.
- **Why**: one write window keeps validation and defaults from diverging.

<!-- generated: spec-links — do not edit -->
- **Code**: `SettingService#updateSettingFields`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **the agent's tool enumeration, modes and Branch**: `mcp_server_forward.md`.
- **which window a new capability is exposed through**: `ui_ux.md`.

## Appendix

### Open questions

- **TUI-I4 — where web-only admin metadata's logic lives.** Option "web_quvi owns the logic": web_quvi handles the op
  itself and reaches storage only through the quvi-data surface, so quvi-data holds only the data. Option "quvi-data holds the logic
  too": since the store is quvi-data's, the op's logic sits in quvi-data and web_quvi only assembles the screen, which reads
  against "quvi-data core does not take it in". Today web_quvi has no store of its own and reaches product state only
  through the quvi-data API. Eval Case management is not in this question: it is a shared admin function whose logic is
  quvi-data's (TUI-I1).
