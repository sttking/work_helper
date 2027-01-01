# Audit Log — Business Intent

> ID prefix: AU

## 1. Purpose / Why

On-premises customers ask during adoption review **"is it recorded who did what?"** That splits in
two: what a person **read**, and what a person **changed**. A conversation's content — the question,
generated SQL and result — stays with the conversation and its lifetime (`conversation.md`), so the
**asker's own** reading of it is not recorded here. This domain owns operations that change settings, fix
permissions, move people, or come in at the door, **and an operator opening somebody else's
conversation**: the conversation holds what was asked, not who looked at it. The record answers "what
happened" and, with equal weight, "who tried what and was blocked"; in the permission domain the blocked
side sometimes matters more. So **whether it was allowed sits in the same line**, and so does **where the
request came from**.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| allowed | The operation passed. |
| blocked | The operation did not pass; Reason says why. |

### Actions

| Action | Meaning |
|---|---|
| record | Append one line to the Audit Log. |
| record directly | The operation's own path records it, not the common entrance. |
| exclude | Keep a path out of the common entrance's recording. |
| truncate | Cut the request summary at its length cap. |
| mask | Put a marker in place of a secret value in the request summary. |
| surface | Make a recording failure visible instead of swallowing it. |
| classify | Derive a line's Action kind from its Action. |
| export | Hand out the lines that match as one file, unchanged (AU-C15). |

### Other terms

- **Actor**: who did it (AU-I5). **Action**: what was attempted. **Target**: what it was done to.
  **Allowed**: whether it passed (States). **Reason**: why not.
- **Origin**: where a request came from — Client IP, channel, request ID, user agent (AU-C7). Not the
  Actor; it says nothing about who.
- **Token ID**: the `jti` of the access token a request carried, as its issuer wrote it. **Acting client**: the client a
  trusted external issuer's token names as the one calling for its person — its `client_id`, else `azp`. Neither is the Actor.
- **Call ID**: the id quring gives one call it sends to the data surface; it travels as the `X-Request-Id` of
  every request that call makes (AU-C16).
- **Owner**: the person whose conversation (session or workflow) it is. **Opening** a conversation: a
  request for the conversation's detail, result or result rows (AU-C8).
- **Request summary**: the front part of the request, kept on the line.
- **Common entrance**: the one point write requests pass through (AU-I4).
- **Action kind**: the group a line is shown, filtered and counted under (AU-C5).
- **quring**: the part of the product a person signs in to and the only issuer of tokens (`quring_identity.md`).
  It keeps an Audit Log of its own (AU-A5); "quring's lines" are that one's.

## 3. Invariants

#### AU-I1 · The Audit Log is append-only
- **Applies to**: the Audit Log
- **Rule**: no operation edits a line. The only operation that deletes one is the retention purge
  (AU-C10), which picks lines by age alone; otherwise there is only record and read.
- **Why**: an editable record is not a record. A mere promise lets the next maintainer write cleanup
  code that looks normal in review; with no such operation it cannot be written. The one deletion
  that exists is a deployment's own retention choice, off by default, and cannot pick a line by anything but its age.
- **See**: AU-C10

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLog` · `AuditLogQueryRepository` · `AuditLogRepository`
- **Tests**: `AuditLogAppendOnlyTest` · `AuditLogRetentionTest`
<!-- /generated -->

#### AU-I2 · A blocked operation leaves the same line
- **Applies to**: every line
- **Rule**: a line is time · Actor · Action · Target · Allowed · Reason · request summary. Allowed and
  blocked operations are recorded **in the same table, in the same shape**.
- **Why**: a success-only record cannot answer "what was blocked". Access shaping and table refusals
  and failed Universe assignments take that shape, and reviews mostly ask about it. Claiming
  that after-the-fact monitoring suffices for operations run without prior approval requires showing
  what was blocked.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter#doFilterInternal` · `McpDataPlaneService#callTool` · `ToolDispatcher#executeTool`
- **Tests**: `AuditLogFilterAsyncWriteTest` · `AuditLogFilterOpensConversationTest` · `AuditLogRefusalsShareTheTableTest` · `AuditLogRefusedWriteTest` · `McpDataSurfaceFirstPartyReadsTest` · `McpPreDispatchRefusalAuditTest` · `McpSecretCardDoorFiltersTest` · `McpSecretCardRefusalAuditTest` · `McpServerBranchPromptTest` · `McpServerStatelessBoundaryTest` · `RefusedRecipientSaveIsAuditedByNameAndReasonTest`
<!-- /generated -->

#### AU-I3 · One table, two entrances
- **Applies to**: every operation this domain records
- **Evaluation**: first matching row, top to bottom

| # | Condition | record | exclude |
|---|---|---|---|
| 1 | it does not arrive as a request: an MCP-connected agent's tool call, reads included, the Branch prompt a person runs on the MCP surface to create or switch a Branch (a refused one is recorded the same way, blocked), and a person's decision answering that call's elicitation (its line is the one the screen's own path for that decision gets at the common entrance, blocked when refused); the scheduler; a Universe grant an Assignment Condition fires with no person; a role an IdP mapping sets at login (Actor "IdP"); a second factor a deployment setting resets at start-up (Actor "bootstrap") | record directly | yes |
| 2 | it arrives as a request, but the common entrance cannot read its Actor and Target: login, its second-factor steps included (verify, enroll begin and confirm) (the Actor is a self-claimed identity, the Target the means of entry); logout (the session lives in the front end, so its end reaches quvi-data only as the front end's report); a confirmation card's [Apply] (the Target is the item in the tool call the card carries, so its line is that tool call's; a press refused before the tool runs is recorded as the same tool line, blocked); a confirmation card's [Decline] when the card carries a write `ExecuteSql` (its line is the Write line AU-C9 names; the decline of any other card is not handed over and is recorded at the common entrance as a write request); the chat card's [Approve] and [Decline], and the report screen's ask, call and decline of a saved write from a saved report or a draft (the line is the Write line AU-C9 names, or the tool line of a gate that refused it before; a press refused before any such line, such as a card of another person's conversation or a Data Endpoint the document does not embed, is not handed over and is recorded at the common entrance); a Masking Release request, its cancel and its decisions (approve, reject, revoke), and the external approval source's decision callback (the line is the approval line AP-I9 names, whose Actor is the person or the source's decider as it named itself; a request refused before that line is written, such as an unreadable or oversized body, is not handed over and is recorded at the common entrance); a Pipeline file upload (the line is the upload's own, name, size and sha256 in its summary, refused ones included; a request refused before the service, such as an unreadable file, is not handed over and is recorded at the common entrance) | record directly | yes |
| 3 | it arrives as a request but is no one's operation: web_quvi pushing its own log lines to quvi-data; the Branch-pointer keep-alive a screen sends by itself after a write (the write has its own line; an explicit Branch switch is a person's operation) | not recorded once it reaches its handler; a request blocked before it is recorded at the common entrance (AU-C2) | no |
| 4 | otherwise | at the common entrance (AU-C2) | no |

- **Also**: a change the system makes as the consequence of a request that is itself recorded (a UI check mode lowered
  to Read only because its account was granted System Admin or Access Admin, AR-I26) is recorded directly as its own
  line for the account it changed, with the person who made the request as Actor — the request's line says only what
  was asked.
- **See**: AU-I9 · AU-C3
- **Why**: the common entrance cannot catch everything, but with two tables a reader of one does not
  know what they missed. One table makes **"not here means it did not happen"** hold, which
  is this record's whole value; a builder only decides which side a path is on. Without exclusion one
  operation becomes two lines.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter#shouldNotFilter` · `McpPersonDecision#recorded` · `McpServer#ENDPOINT_LEGACY` · `ToolDispatcher`
- **Tests**: `ADataConnectionReadsTheBranchOnItsUrlTest` · `ApprovalLineIsNotRecordedTwiceTest` · `AuditLogFilterContextPathTest` · `ConfirmCardApplyServiceTest` · `DirectWriteLineIsNotRecordedTwiceTest` · `McpDataSurfaceFirstPartyReadsTest` · `McpPersonDecisionAuditTest` · `McpPreDispatchRefusalAuditTest` · `McpSecretCardDoorFiltersTest` · `McpSecretCardRefusalAuditTest` · `McpServerBranchPromptTest` · `McpServerStatelessBoundaryTest`
<!-- /generated -->

#### AU-I4 · The common entrance records automatically
- **Applies to**: the common entrance
- **Rule**: it records uniformly at one point, not per operation, so a new operation surface is caught
  without changing it.
- **Why**: per-operation recording leaves a place to forget with every new operation, and **an omission
  has nowhere to be counted**. Once "did not happen" and "was not recorded" look alike, the table
  loses its value.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter` · `SecurityConfig#filterChain`
- **Tests**: `AuditLogRefusedWriteTest`
<!-- /generated -->

#### AU-I5 · The Actor is what actually did it
- **Applies to**: the Actor of every line
- **If all**:
  - a person did the operation
- **Then**: record that person's identifier as Actor
- **Otherwise**: record what did it (e.g. "IdP", "bootstrap") as Actor. Never blank, never a person who did not do it.
- **Why**: Universe assignment also happens by condition (UNI-I15). A blank reads as a missing record;
  naming the person who called makes an act they did not do theirs.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogService#recordAs` · `ProspectorReadRecords` · `QueryGuardScheduleDispatcher` · `ToolDispatcher` · `UniverseAssignmentService#reassign`
- **Tests**: `IssueOpenedNotificationTest` · `McpDispatchActingUserIncidentTest` · `McpEventRecipientSubscriptionTest` · `McpNotificationToolServiceTest`
<!-- /generated -->

#### AU-I6 · A recording failure does not block the operation
- **When**: recording a line fails
- **Then**: the operation proceeds; surface the failure, never raising it into the operation
- **Otherwise**: —
- **Why**: blocking would also block **the operations that fix the recorder's fault**; swallowing it
  hides the gap. Do not block, but make it visible (AU-A2).

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogService#recordAs` · `AuditLogWriter` · `AuditTargetNamer#nameOf`
- **Tests**: `AuditLogFilterNeverFailsTheRequestTest` · `AuditTargetNamerTest`
<!-- /generated -->

#### AU-I7 · Secret values are recorded as a marker
- **When**: a request summary is recorded
- **If any**:
  - a value in it is a secret
- **Then**: mask that value
- **Otherwise**: record it as is (AU-C1)
- **Why**: the Audit Log is widely readable and long-lived; with secrets it would be a secret store.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter#maskBody` · `AuditLogService#maskIfSecret` · `ToolDispatcher#summarize`
- **Tests**: `AuditLogRefusalsShareTheTableTest` · `AuditLogSecretMaskingTest`
<!-- /generated -->

#### AU-I8 · Login is recorded whether it succeeds or fails, and so is the end of a session
- **Applies to**: every login attempt; every logged-in session that ends
- **Rule**: successful and failed logins alike are recorded. A logged-in session's end is recorded as
  logout under the person whose session it was, with the Target telling how it ended: `user` when the
  person logged out, `timeout` when it ended for lack of use, `pushed_out` when a newer login of the same account
  in another browser pushed it out (AR-I28), `allowed_email_removed` when a System Admin took the account's address
  off the allowed emails (PID-I42).
- **Also**: a session the same person's new login replaces in the same browser records no logout (the login is the
  next line), nor do sessions ended by shutting the server down — neither is the person leaving. A session another
  person's login replaces, or one a password step left waiting for the second factor replaces, records
  `user` — the line after it is not this person's login, or may never come. A pushed-out session's line is its only
  one: when its browser is later refused or its idle time passes, nothing more is recorded.
- **Also**: a session the system ends records no logout when the reason is already recorded just before it —
  a link-entry session whose account has since been given roles leaves its failed login line (`account has
  roles`) and nothing more. The person did not leave, nor did the session go unused.
- **Also**: an address that has reached the per-address failure limit is refused before the password is
  checked (AR-I4a). Such a block is recorded as one blocked login, for its first refusal; the further
  refusals from that address until the block ends leave no line.
- **Why**: without failed logins the attempt is invisible; and without this front of the "who" no
  later line can say how its Actor got in. A blocked address can knock without end, and the login id on each
  knock is the caller's choice, so a line per refusal would grow the record without bound while the failures
  that led to the block are all recorded already.
- **Not covered**: the one line carries the login id of the first refusal only. The ids tried later in the
  same block and how many refusals followed are not in the record; the server log holds them.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuthController#login` · `AuthController#recordLogin` · `AuthController#recordLogout` · `McpServerController` · `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginSessions.java`
- **Tests**: `LogoutRecordTest` · `MalformedLoginIsRecordedTest` · `MalformedSecondFactorStepIsRecordedTest`
<!-- /generated -->

#### AU-I9 · Reads a conversation holds are not recorded; reads none holds are
- **Applies to**: every read
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | the conversation's **Owner** reads what it holds: what was asked, which SQL ran, what came back | no |
| 2 | someone **other than the Owner** (an operator) opens a conversation — allowed or blocked | yes, as Read, once per opening (AU-C8) |
| 3 | which Semantic Layer items the agent received as candidates and used | no; Analysis evidence holds it, viewed per item in `semantic_layer_retrieval.md` §4.8 |
| 4 | an operator reads Semantic Layer definitions (a GET at the common entrance) | yes, as Read |
| 5 | an MCP-connected outside agent calls a read tool (that surface makes no Trace and no conversation record) | yes, as Read |
| 6 | otherwise | decide: no (only rows 2, 4–5) / yes (every read no conversation holds) |

- **Why**: two copies of one fact leave no authority when they diverge, and the axes live differently:
  reads live with the conversation, operation records outlast it (AU-A1). That ground covers **the asker's**
  record. The conversation does not hold **the reader's** record: nothing in it says that an operator
  opened it, from where, or that an attempt was refused. With no other holder there is no ground for
  leaving it out, the read would be nowhere, and "not here means it did not happen" (AU-I3) would fail
  for reads. Where each of the asker's questions came from is the conversation's too (CV-I15).

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter#doFilterInternal` · `AuditLogFilter#isDefinitionRead` · `ConversationReadTargets#match` · `ToolDispatcher#READ_ONLY_TOOLS` · `ToolDispatcher#recordingReads`
- **Tests**: `AuditLogFilterContextPathTest` · `AuditLogFilterOpensConversationTest` · `McpDataEndpointAuditTest` · `McpDataSurfaceFirstPartyReadsTest` · `McpReadCallsAuditedTest` · `ToolDispatcherAuditRowTest`
<!-- /generated -->

## 4. Contracts

#### AU-C1 · One line
- **Applies to**: recording one line
- **Rule**: input is (Actor, Action, Target, Allowed, Reason, request summary). The recorder stamps the
  time; a time the request carried is not trusted. The request summary is truncated at its cap and
  masked (AU-I7). Failure follows AU-I6. The recorder also reads the Origin, Token ID and Acting client from the
  request it runs in (AU-C7); the caller does not pass them. The line of a tool call received over MCP that
  reached the tool's dispatch also carries the Universe its Actor stood in at that call; other lines and lines
  before this contract carry none. It does not decide who reads the line (AU-C4).
- **Why**: the time is the recorder's fact, not the request's claim. The same holds for where a request
  came from. Deleting an account clears its Universe (AR-I16), so a count per Universe that must outlive the
  account (AW-I4) needs the line to hold it.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLog#AuditLog` · `AuditLogService#recordAs`
- **Tests**: `AuditLogCarriesOriginTest` · `AuditLongTargetKeepsRowTest`
<!-- /generated -->

#### AU-C2 · What the common entrance records
- **Applies to**: requests at the common entrance, allowed and blocked alike
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | the path records directly, or is no one's operation and was accepted (AU-I3) | no |
| 2 | the screen's periodic status poll, GET or POST (Query Guard Bench load progress) | no |
| 3 | a write request | yes |
| 4 | a Semantic Layer definition read, caught over all Semantic Layer paths, not path by path | yes |
| 5 | a GET that opens a conversation (AU-C8), unless the requester is its Owner | yes |
| 6 | otherwise | no |

- **Also**: Action and Target are derived from what the request was; with no human-readable name the
  raw form is kept. A handler that accepted a request may add one note to its line's request summary, for what the
  body does not say (the value a setting had before); a blocked request's line has none.
- **Why**: catching by path space keeps AU-I4 for reads; one view must not become dozens of lines.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter#actionOf` · `AuditLogFilter#shouldNotFilter`
- **Tests**: `AuditLogFilterContextPathTest` · `AuditLogFilterNoteTest` · `AuditLogFilterOpensConversationTest`
<!-- /generated -->

#### AU-C6 · The Target names the Semantic Layer item
- **Applies to**: lines for requests and agent tool calls pointing at a Semantic Layer item (semantic table,
  Expression, Join, semantic column, Branch)
- **Rule**: the item's name is the Target, read **before** the request reaches its handler, since after
  a delete there is no row to read. An agent tool call's line has the same shape: the Target is the
  item its argument points to, and the utterance coordinate (workflowId) goes in the request summary.
- **Why**: filtering by a semantic table must catch a person's and an agent's changes alike.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter#doFilterInternal` · `AuditTargetNamer` · `ToolAuditTarget#of`
- **Tests**: `AgentLineNamesTheSemanticItemNotThePhysicalNameTest` · `AuditLogFilterTargetTest` · `AuditTargetNamerTest`
<!-- /generated -->

#### AU-C3 · Paths outside the common entrance
- **Applies to**: a path that records directly
- **Rule**: **this spec knows which paths are outside**: AU-I3 rows 1–2. Read tool calls are
  recorded on the MCP surface (AU-I9). A new outside path is
  first added to that list and, with it, to the entrance's exclusion list.
- **Why**: a path missing from the exclusion list records each operation twice.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter` · `McpDataPlaneService#callTool` · `ToolDispatcher#recordIfOperation`
- **Tests**: `ApprovalLineIsNotRecordedTwiceTest` · `AuditLogFilterContextPathTest` · `AuditLogFilterExclusionsAreLivePathsTest` · `AuditLogRefusalsShareTheTableTest` · `DirectWriteLineIsNotRecordedTwiceTest` · `McpDataEndpointAuditTest` · `McpReadCallsAuditedTest` · `ReadOnlyToolsAuditAsReadTest`
<!-- /generated -->

#### AU-C4 · Reading the Audit Log
- **Applies to**: reading the Audit Log
- **Rule**:
  - newest first; a reader holds one of the roles that read it (Universe Admin, System Admin, Auditor, Access Admin;
    AR-C1)
  - System Admin, Access Admin and Auditor read every line. A Universe Admin holding none of them reads only lines
    whose Actor or Target is a person of its own Universe, by that person's current assignment; with no Universe of
    its own it reads none. Counts per kind follow the same range.
  - filters: period, Actor, Action kind, Target fragment, Allowed, channel, Token ID, request ID; matching lines are
    counted per kind. Token ID and request ID match a line's value exactly
  - it starts on **changes and blocked**: lines whose kind (AU-C5) is not Login · Logout, Read or Other, plus every
    blocked line. **All** lines are one choice away. Both choices report their line count under the other filters;
    counts per kind ignore the choice, and on changes and blocked the counts of the other three kinds are still
    reported
  - choosing a channel leaves out lines recorded with no request (AU-C7)
  - the lines of a page are available as soon as they are read; the line count, both choices' counts and the counts
    per kind follow. While reading, the previous lines and counts are not presented as the new result
  - a Target fragment is searched in the Target and the request summary
  - a line's Client IP, channel, request ID, user agent, Token ID and Acting client, and its full Reason and request
    summary can be read
  - lines in a row with the same Actor, Action, Target, Allowed and Reason are reported as one line with their count
    and first – last time, and each of them can still be seen as it is. Grouping stays within a page
  - an agent reads the same with the tool `ReadAuditLog`: on the operator tools, and the same tool on the data surface, where it is
    listed only to a reader, refused to anyone else, reads no Branch, and each call is a Read line (AU-I9 row 5)
  - lines can be kept to those whose Action starts with a given text: a tool call's Action is `tool.` and the tool's
    name, so the MCP Gateway screen's list of calls is this filter
- **Why**: a record open wider than the operations becomes a list of the operation surface. A line
  whose name was not read has only the path or utterance coordinate as Target, the item in arguments. A
  Universe Admin operates inside its own Universe (AR-I1); every line would show it who works in the other
  Universes and what they did, blocked logins included. Reads and logins pile up just from opening admin screens;
  shown first, they push off the first page what an audit looks for first: what changed and what was blocked. A
  repeat such as a blocked login retried for minutes is one event; one line per attempt pushes off the edits and
  merges between them, while grouping drops no line. Counting reads every matching line while a page stops once it is
  full, so the lines wait for no count; with no sign that a read is under way, a slow read looks like a hang
  or a filter that did not apply.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogController#parseChannel` · `AuditLogController#read` · `AuditLogQueryRepository` · `AuditLogReadScope#narrow` · `AuditLogService#search` · `McpAuditLogReadToolService`
- **Tests**: `AuditActionKindFilterMatchesLabelTest` · `AuditLogReadUniverseScopeTest` · `ReadAuditLogHandlerTest` · `ReadAuditLogOnTheDataSurfaceTest`
<!-- /generated -->

#### AU-C5 · Action kind
- **Applies to**: a line's Action, for display, filtering and counting
- **Evaluation**: first matching row, top to bottom

| # | Condition | classify |
|---|---|---|
| 1 | a Semantic Layer read run as POST (preview; on past lines, the removed Retrieval preview's search trial) | decide: Read / Other (never Edit) |
| 2 | an edit the answering agent submitted, or an operator handling it | Suggestion (a person applies it) |
| 3 | a Pull Request review whose verdict in the request summary is approve | Approved |
| 4 | a Pull Request review whose verdict is request changes | Changes requested |
| 5 | a Pull Request review whose verdict cannot be read | Review |
| 6 | opening a Pull Request (approval request) | Pull Request opened |
| 7 | cancelling a Pull Request | Pull Request cancelled |
| 7a | declining another's Pull Request without merging it (SV-C21) — not a cancel, which only its proposer does | Pull Request declined |
| 8 | merging a Pull Request | Merged to main |
| 9 | a revert | Reverted |
| 10 | other Branch work | Branch work |
| 11 | other changes on the version axis: Semantic Layer items, Eval Case, node wiring, context (screen, tool), Column Label correction; and a Guard Rule added, changed or deleted (screen or card; not a trial judgement) | Edit |
| 12 | approval policy or Semantic Table Owner | Review policy · Semantic Table Owner |
| 13 | a role | Role |
| 13a | a write `ExecuteSql` received (AU-C9) | Write |
| 14 | login or logout | Login · Logout |
| 15 | a read AU-I9 records | Read |
| 16 | otherwise | Other |

- **Also**: classify at read time and never store the kind, so a changed rule rereads past lines.
  Display, filtering and counting read **one rule table**.
- **Why**: two tables would let a line filtered as Approved show as Edit.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditActionKind#RULES` · `AuditActionKind#of` · `AuditLogQueryRepository#count` · `AuditLogRowDto#of`
- **Tests**: `AuditActionKindFilterMatchesLabelTest` · `BranchWriteToolsAuditAsEditTest` · `ConfirmCardToolsAuditAsEditTest` · `McpDataToolNameCaseTest` · `ReadOnlyToolsAuditAsReadTest`
<!-- /generated -->

#### AU-C9 · What a write records
- **Applies to**: every write `ExecuteSql` receives (SX-C6) and every saved write made, edited or called (SX-C9),
  refused, declined, approved or run, wherever it was called
- **Rule**: recorded whether or not that caller's reads are recorded (AU-I9). Every line holds the statement and the
  SX-C3 row and reason that made it a write. A refused write is one line, holding the SX-C6 row that refused it. A
  write put to a person is two lines: one when it is asked, holding the write breakdown
  (QB-C12), and one when the person decides, holding the decision, the reason they gave for declining, and, once run,
  the outcome — success with rows changed, or the error kind: permission denied, syntax, other, the session no longer
  being the approver (SX-I10), a row outside the person's row rule (SX-C6), or the result row cap with the rows changed and the cap (SX-C10). Both lines
  name the DB Source the statement was judged on. The Actor of a refused or asked line is the requester; the Actor of
  a decision line is the person who decided.
  - a line names how the person was asked when that is not the operator tools' confirmation card: the chat card or form elicitation.
  - a saved write's lines name its Data Endpoint; a call's lines also hold the values and the person who approved the
    endpoint when it was made. Approving a saved write is a decision line with nothing run. A call is asked of no one
    (SX-C9), so it is one line, a refusal or a run, whose Actor is the caller; the approval it runs on is the one that
    line names.
- **Why**: the record of what was judged, asked and decided, and of what the engine refused anyway, is the material for
  correcting the judgment (ADR ettnq4); a write whose line depended on the caller's read recording would be missing exactly
  where no screen saw it. Asking and deciding are separate requests, and a question nobody answers has no decision —
  one line written at the decision would lose every ask that was left unanswered.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentWriteService#declined` · `AgentWriteService#respond` · `ExecuteSqlHandler#recordedElsewhere` · `WriteAuditLine` · `WriteErrorKind#of` · `WriteTrail`
- **Tests**: `AgentWriteServiceTest` · `ConfirmCardApplyServiceTest` · `ExecuteSqlAsksBeforeAWriteTest` · `McpOperatorWriteLinesNameTheAskTest`
<!-- /generated -->

#### AU-C7 · Where a line came from
- **Applies to**: every line recorded while a request is being served
- **Rule**: the line carries the request's **Client IP**, **channel** (`web` · `api` · `mcp` · `console` · `direct`),
  **request ID** and **user agent**, and, when the request carried an access token that passed verification, that
  token's **Token ID** and the **Acting client** it names (none when it names none; quvi-data's own tokens name none). Lines with no request (scheduler,
  Assignment Condition, an agent's tool call) carry none of them, and lines before this contract carry none. A line
  recorded for the request off the thread that received it (a tool's parallel step) carries the same values.
  - When the caller is the front end (web_quvi) — an identity set by API key — the values are the ones it
    forwards from the original browser request. For any other caller, a forwarded value is ignored and the
    socket's address and the request's own headers are used.
  - A forwarded value that is not shaped like an IP or request ID is dropped; control characters are
    removed from the user agent.
  - With no request ID forwarded, the proxy's `X-Request-Id` is used, then the ID core's own log lines carry for
    that request (SS-I10) — a line always has one when it has a request, and it is the one the logs carry.
- **Why**: the socket quvi-data sees is web_quvi's, not the operator's terminal, so the original address must be
  forwarded; trusting that header from anyone would let a caller write any address into the record. The same
  trust as the identity header (`X-Quvi-User-Id`) is the model.
- **Also**: the front end chooses the Client IP it forwards by the trusted-proxy walk of the front end's own
  spec: the connection's peer, unless the peer is a trusted proxy, and then the first address of
  `X-Forwarded-For`, walking from the right, that is not a trusted proxy. The deployment's job is to list
  the trusted proxies.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogService#recordAs` · `AuditOrigin#markToken` · `AuditOrigin#of` · `AuditOrigin#requestIdOf` · `McpOAuthAuthenticationStrategy#authenticate` · `MdcFilter#currentRequestId`
- **Tests**: `AuditLineNamesTheRequestsTokenTest` · `AuditLogCarriesOriginTest` · `AuditOriginTest` · `KeyCheckedAuthLinesCarryTheBrowsersOriginTest` · `LinesWithNoRequestCarryNoOriginTest` · `McpServerStatelessBoundaryTest` · `OneRequestIdPerRequestTest`
<!-- /generated -->

#### AU-C8 · What opening a conversation records
- **Applies to**: GET requests at the common entrance (AU-C2 row 5)
- **Rule**: the unit is **an opening**, not a call. The screen's follow-up calls are not lines.
  - **Opening**: a session's detail; a workflow's detail or result; the first page (offset absent or 0) of
    a result's rows; a result's rows as CSV or XLSX; the Analysis evidence records.
  - **Not an opening**: later pages of rows; report, node state and generation calls made from an opened
    workflow; lists.
  - **Owner**: when the requester is the conversation's Owner, no line. When the Owner cannot be read (the
    conversation does not exist), the opening is recorded — a guessed ID is an attempt.
  - Action is the request's own method and path pattern, so it classes as Read (AU-C5). Target names the
    session or workflow and its Owner. Allowed and Reason follow the response status, so a refused attempt
    is the same line.
- **Why**: a screen calls several endpoints per view; a line per call would make one look into dozens of
  lines (AU-C2). A line per opening answers "who looked at whose conversation, when, from where".
- **Also**: lists are outside because they show a question's front only; whether they count is an open
  question (Appendix).

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter#doFilterInternal` · `ConversationReadTargets#match` · `ConversationReadTargets#matchRowsLink` · `ConversationReadTargets#ownerOf`
- **Tests**: `AuditLogFilterLeavesTheBodyToTheHandlerTest` · `AuditLogFilterOpensConversationTest` · `ConversationReadTargetsTest`
<!-- /generated -->

#### AU-C10 · Retention
- **Applies to**: lines older than the deployment's retention period
- **Rule**: a deployment sets how many days a line is kept. The default is 0, which keeps every line forever.
  With a positive period, a periodic purge deletes the lines recorded earlier than that many days ago and nothing
  else; one instance runs it at a time, in slices, so a backlog is cleared over several runs. A purge that deleted
  lines leaves one line of its own (Actor "audit-log-retention", Action `audit-log.purge`; the Target is the cut-off
  time and the request summary the number deleted).
- **Why**: customers must keep access and change records for a fixed number of years and must be able to show that
  the period is a setting, not a habit; but a record nobody may ever delete grows without bound. The default stays
  forever because an unset period must never destroy evidence, and the purge's own line keeps the deletion
  itself on the record. A purge that picks by anything but age would let cleanup choose which history to lose (AU-I1).
- **See**: AU-I1

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogRetentionRepository` · `AuditLogRetentionScheduler#purgeBefore` · `AuditLogRetentionScheduler#purgeExpired`
- **Tests**: `AuditLogRetentionTest`
<!-- /generated -->

#### AU-C11 · quring's lines and their Action kinds
- **Applies to**: every line quring records, for display, filtering and counting
- **Evaluation**: first matching row, top to bottom

| # | Condition | classify |
|---|---|---|
| 1 | a preset layer (a person's or the organization's, kept from before presets were removed), an app, the signing key or a Signup Code changed, an MCP Server registered on quring or removed, for everybody (PID-I36) or by a person for themselves (MSV-I17), a person connected to an MCP Server as themselves or no longer (PID-I37), a remembered approval made or ended (BND-C3), an Ask Order made, changed or deleted (ASK-I3), or custom context was changed, committed, restored, imported, or an Approval Request for it requested, approved, declined or cancelled (ACC-I29) | Edit |
| 2 | a Custom Role changed, an administrator changed a person's account, the roles an IdP mapping gives changed, a Group or a person's kept Request Attributes changed or were refused, SCIM changed a person or an IdP group or was refused, or the SCIM token or which IdP values are kept changed | Role |
| 3 | a write confirmation asked, approved, rejected, expired, cancelled, or a decision on it refused | Write |
| 4 | a sign-in step or its refusal, a session's end (AU-I8), signing up, a person changing their own account (name, password, second factor, recovery codes) or its refusal, an IdP identity bound or the roles an IdP mapping gives applied, a token issued or refused, an outside client's grant revoked | Login · Logout |
| 5 | Semantic Context read, allowed or refused | Read |
| 6 | otherwise | Other |

- **Also**: `Other` holds a tool call and its result, an answer shared, a file an App's host saved for the person
  (QAP-I9), a retention purge, a refused Permission or role gate, and any action no row names.
- **Also**: a quring line is time · Actor · Action · Target · Allowed · Reason, plus the Session, Workflow and write
  confirmation it belongs to, the sizes of a tool's arguments and result, the App that made the call, and, for a
  call sent to the data surface, the Call ID and Token ID AU-C16 names, and, for an act at one of the agent's
  boundaries, its Basis and the Limit Version in force (BND-I5). It holds names, codes, ids and sizes only —
  no tool argument, result, request summary or secret, but a PC file's path where the deployment sets it (PCF-C6) — so masking (AU-I7) has nothing to mask. The kind is classified
  at read time and never stored, as AU-C5's is.
- **Also**: beyond AU-I8, quring records a refused role gate (System Admin, Access Admin) as a refused Permission
  line naming the role, and every write to what the whole deployment stands on — an app, the signing
  key, a registered MCP Server — as a line naming who made it. A paused login id is recorded as AU-I8 records a blocked address: once, at the
  first refusal of the pause.
- **See**: BND-I5 · BND-I6 · BND-I7
- **Why**: quring's lines are written beside the conversation, where a tool's arguments and results are customer
  data; names, codes and sizes are the most a widely read record may keep. Applying the IdP's roles is recorded at every
  IdP sign-in whether anything changed or not, so as Role it would bury the changes under sign-ins. A refused gate is
  Other, yet the default view shows it, since it shows every blocked line (AU-C4).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditEntry.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditKind.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditLogReader.java`
- **Tests**: none
<!-- /generated -->

#### AU-C12 · Reading quring's Audit Log
- **Applies to**: reading quring's lines on a deployment that has quring's screen (AU-C13)
- **Rule**: AU-C4 holds, with these differences:
  - a Universe Admin holding none of the other reading roles reads the lines whose Actor is a person who now shares a
    Universe with it through their Groups (PID-I20 row 4); with no Universe of its own it reads none. A quring line's
    Target is never a person
  - the filters are period, Actor, Action kind, Target fragment and Allowed; there is no channel, since the lines carry
    no Origin (Appendix). A Target fragment is searched in the Target and in the Session, Workflow and write
    confirmation the line belongs to, and its characters are matched as written, none as a wildcard
  - a line's Session, Workflow, write confirmation, sizes, Token ID and Call ID can be read where AU-C4 reads its Origin
    and request summary
  - a person holding none of the reading roles is refused. Reading on the screen, allowed or refused, leaves no line
    (AU-C2 row 6)
- **Why**: the same question — who did what, and what was blocked — is asked of both records, so a reader meets the
  same range, views and counts on either. What differs is only what a quring line holds.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditLogAccess.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditLogController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditLogReader.java` · `quvi-web/frontend/src/audit/AuditLog.tsx`
- **Tests**: none
<!-- /generated -->

#### AU-C13 · quring's Audit Log screen is a deployment setting
- **Applies to**: quring's Audit Log screen and the read it draws from (AU-C12)
- **Rule**: a deployment turns the screen on; unless it does, the screen is off. While it is off, the read answers as
  a path that does not exist, to every caller and before looking at who calls; the menu has no Audit Log row; and the
  screen's address shows that this deployment has no such screen. While it is on, AU-C12 holds unchanged. The setting
  switches the screen and its read only — quring records its lines (AU-C11) and keeps them the same either way.
- **See**: AU-A5
- **Why**: quring's Audit Log is reviewed by agents, not by people reading a screen; the screen is for the
  deployments whose auditors require one. Off by default, a deployment does not carry a read of its whole record that
  nobody there asked for. An absent read cannot be told from a path that never existed, so an off deployment offers
  nothing to try a role against, and the menu needs no rule of its own to hide the row.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditLogController.java` · `quvi-agent/src/main/resources/application.yml` · `quvi-web/frontend/src/App.tsx` · `quvi-web/frontend/src/audit/api.ts`
- **Tests**: none
<!-- /generated -->

#### AU-C14 · quring Orchestrator reads quring's Audit Log
- **Applies to**: `ReadAgentAuditLog`, quring Orchestrator's read of quring's lines
- **Rule**:
  - a turn offers it only when the account that opened the turn holds a role that reads quring's lines
    (AU-C12), as `ReadAuditLog` is loaded only for the roles that read the data surface's (AU-C4); a Group turns it
    off as any tool (PID-I31). Every call judges the account's range again, and an account that no longer reads is refused as
    AU-C12 refuses
  - it reads what AU-C12 shows that account on the screen — the same range, views, filters, counts and grouping
    (AU-C4) — whether or not the deployment has the screen (AU-C13). An unknown view or Action kind is refused, never
    widened to every line. A day in its period is a day in the turn's time zone,
    and a line's time comes back in that zone
  - its name is not the data surface's tool's, and it tells the model that the data surface's record is not in it:
    each record is read by its own tool, and answering from both is the agent's work (AU-A5). The data surface's record
    is read with `ReadAuditLog` on the data surface the turn attaches, which a reader has (AU-C4). Where that tool is not
    in the turn, the answer says that record was not read
  - a call leaves no Audit Log line, allowed or refused (AU-C12); the Workflow holds it as it holds every tool call of
    the turn
- **See**: AU-C4 · AU-C12 · AU-C13 · AU-A5
- **Why**: an audit question is asked of a record, and a reader who must not see a line on the screen must not get it
  from the agent either; offering the tool to someone it would refuse only spends a call. One name for two records
  would let one hide the other (a built-in tool stands in front of an attached server's tool of the same name), blur
  which record a call read and which a Group turned off, and a model reading one record alone reports "nothing
  happened" for what the other holds. AU-C11's tool-call lines are of calls that leave quring — to an attached
  server, or out to web search; this read stays inside it, and the turn already records it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditLogAccess.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/audit/ReadAgentAuditLogTool.java`
- **Tests**: none
<!-- /generated -->

#### AU-C15 · Exporting the lines as a file
- **Applies to**: exporting quvi-data's lines through the data surface's tool `ExportAuditLog`, and reading the resource it
  hands out
- **Rule**:
  - who reads which lines is AU-C4's: System Admin, Access Admin and Auditor every line; a Universe Admin holding none of
    them only lines whose Actor or Target is a person of its own Universe, none with no Universe of its own. A person
    holding none of the reading roles is not offered the tool and is refused both the call and the read. The range is
    measured when the file is read, by the reader's roles and assignment at that moment
  - the filters are AU-C4's: period, Actor, Action kind, Target fragment, Allowed, channel, and changes and blocked or all.
    The export starts on all. An unknown view, Action kind or channel is refused, not ignored
  - the call makes no file. It returns one MCP `resource_link`; the file is made when the same person reads that resource
    on the same surface, with the address, expiry and refusals of MSF-SC9
  - the file is CSV (the default) or XLSX: a header row, then one row per line, oldest first, never folded or summarized,
    with every field a line stores — its ID, time, Actor, Action, Action kind, Target, Allowed, Reason, request summary,
    Origin, Token ID and Acting client (AU-C7), and Universe (AU-C1). A field the line lacks is an empty cell. A field added to lines is added as the last column
  - at most 100,000 lines; a file cut there carries `_first100000` in its name. A file over 20 MB is refused, never cut
    (MSF-SC9)
  - the call and the read are each recorded as a Read line under the person (AU-I9 row 5)
- **See**: AU-C4 · AU-I9 · MSF-SC9
- **Why**: agents read the Audit Log and answer with a summary; a person checking the record needs the lines themselves
  with no agent between, and a customer system that collects records (a SIEM) needs the same lines in a form it ingests.
  One tool on the data surface serves both, through the doors every data call passes. The range is AU-C4's because a
  second reading path wider than the screen would hand one Universe's record to another. Oldest first because a record
  is read and ingested in the order it happened, and a cut file then ends where the next export continues. All lines
  first because the screen starts on changes and blocked only so that reads and logins do not push changes off its
  first page, and a file has no first page. Columns grow only at the end so a system reading them by position keeps
  reading the same ones.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFile` · `AuditLogQueryRepository#oldestFirst` · `AuditLogReadScope#narrow` · `McpAuditLogCatalog#exportTool` · `McpAuditLogExportToolService` · `McpExportFiles`
- **Tests**: `ExportAuditLogReaderRangeTest` · `ExportAuditLogResourceBoundaryTest`
<!-- /generated -->

#### AU-C16 · The two Audit Logs join by Token ID and Call ID
- **Applies to**: a call quring sends to the data surface, and the lines both record for it
- **Rule**:
  - one call is a tool call — with its re-send after a person's confirmation and its decline notice —, a resource read,
    or a Semantic Context read. quring gives it one Call ID and sends it as `X-Request-Id` on every request of
    that call; the data surface records it as the request ID of the lines it records while serving them (AU-C7). A
    request sent outside such a call (a tool list) carries a fresh id of its own and has no quring line
  - quring's lines for the call carry its Call ID, and its result line also the Token ID of the token the call
    carried. The data surface's lines carry the same Token ID (AU-C7)
  - a Token ID covers every call made with that token, and quring reuses a person's token across a run's calls
    (PID-I5): the Token ID joins a run's calls, the Call ID one call
  - neither record copies the other's lines. Joining is the reader's work: it filters one record by the other's Token ID
    or request ID (AU-C4)
- **See**: AU-A5 · PID-I5 · PID-I34
- **Why**: a deployment may run the data surface alone, so each Audit Log stays authoritative in its own store, and one
  record holding copies of the other's lines would leave no authority when they diverge. Two ids each side already
  holds make the join possible without a shared store. The token's id alone cannot tell one call from another, since
  the token is reused; a per-call id travels in the header the data surface already takes from a caller that is not
  the front end.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogQueryRepository` · `AuditOrigin#markToken` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/HttpMcpClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/McpCall.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/QuringAuditLog.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java`
- **Tests**: `AuditLineNamesTheRequestsTokenTest` · `ReadAuditLogHandlerTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions (false-positive guard)

#### AU-A1 · Conversation reads are kept thick there, not here
- **Applies to**: reads (AU-I9)
- **Rule**: recording only some reads is deliberate: only reads with no other authoritative copy have
  it here — and the Owner's own read is held by the conversation, while an operator's opening is not.
- **Why**: the two axes differ in lifetime and authority (AU-I9).

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter` · `ToolDispatcher#READ_ONLY_TOOLS` · `ToolDispatcher#recordingReads`
- **Tests**: `AuditLogFilterContextPathTest` · `AuditLogRefusalsShareTheTableTest` · `McpReadCallsAuditedTest`
<!-- /generated -->

#### AU-A2 · A recording failure is surfaced, not blocking
- **Applies to**: recording failures (AU-I6)
- **Rule**: the opposite of "if it matters, block it".
- **Why**: blocking here would block the operations that fix the fault.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogService#recordAs` · `AuditLogWriter` · `AuditTargetNamer#nameOf`
- **Tests**: none
<!-- /generated -->

#### AU-A3 · The same change also lands in Resources Version and Users Version
- **Applies to**: changes to the definitions those Versions keep
- **Rule**: not a duplicate. This records operations, requests and refusals included; those keep the
  resulting state of changes that passed (`resources_version.md`, AR-I14). The request summary keeps
  only the front part, so "what was set then" is answered there.
- **Why**: each answers a question the other cannot.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogService` · `CheckpointVersionService`
- **Tests**: none
<!-- /generated -->

#### AU-A4 · One person, one account is assumed
- **Applies to**: the Actor
- **Rule**: this spec does not prevent account sharing; `auth_and_roles.md` does.
- **Why**: on a shared account no thickness of this table points to the Actor.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogService#record`
- **Tests**: none
<!-- /generated -->

#### AU-A5 · quring keeps its own Audit Log
- **Applies to**: AU-I3's one table
- **Rule**: quring and the data surface each keep one Audit Log; "not here means it did not happen" (AU-I3) holds
  within each. quring's screen, where a deployment has it (AU-C13), reads quring's lines (AU-C12). No
  screen reads both: an agent reads each with its own tool (AU-C4, AU-C14) and answers from both.
- **Why**: they are separate services, each with its own store, and the data surface keeps no people of its own
  (`quring_identity.md`); one table would need a store both write to, and the data surface is also deployed without
  quring. An audit record is not something a person reads through line by line; the agent sifts it for the
  question.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/QuringAuditLog.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Tamper-proofing.** No hash chain, external sink or write-once medium is required. Standards differ
  in shape; choosing one unasked leaves an unused device. It goes on the one table later.
- **Periodic review of the record.** Same reason as tamper-proofing. Retention is not out of scope (AU-C10).
- **The Owner's own reads of a conversation.** `conversation.md` (AU-I9).
- **Detecting unusual use and alerting on it.** This domain records; it does not judge.

## Appendix

### Open questions

- **AU-C8 — do lists of other people's conversations count as an opening?** They show the front of a
  question. Today they are not recorded.
- **AU-C7 — whose address is the Client IP when an upstream system calls quvi-data?** The line records the address
  of whoever connected to the front end; if that is another system rather than the operator's terminal, it is
  that system's.
- **AU-I9 row 5 — every read no conversation holds, or only rows 3–4?** The stated ground covers every
  such read; the listed cases and AU-C2 cover two. Today the code records only those two.
- **AU-C5 row 1 — is a Semantic Layer read run as POST Read or Other?** The rule says only "not Edit".
  Today the code classifies it as Other.
- **AU-C12 — do quring's lines carry the Origin (AU-C7)?** Today they carry none, so quring's screen has no
  channel filter and no Client IP.
