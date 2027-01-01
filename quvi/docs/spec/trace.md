# Trace — Business Intent

> ID prefix: TR
> Related: `conversation.md` (owner of threads, turns and messages), `../adr/0001-smq-deprecation.md`,
>   `sl_version.md`.

## 1. Purpose / Why

Every agent turn quvi-data records and every Eval run
is recorded on the quvi-data side as the 4-layer trace (Session / Workflow / Node / Generation). The user's history ("how
was this question handled") and the operator's observability ("where and how did this call run") both stand on that same
trace. This spec settles each layer's unit, who owns workflowIds (the issuer differs by entry). All four layers are owned by
core alone; the web entry layer only consumes the trace when a screen expands it and has no trace entity of its own, and
messages are core-owned too (CV-I8).

## 2. Vocabulary

### States

| State | Of | Meaning |
|---|---|---|
| active | node row | In progress. |
| terminal | workflow | No longer running; it ended with a final status. |
| `completed` | workflow status | Ended without blowing up. Says nothing about whether the answer is right (TR-I6). |
| `error` | workflow status | Ended by an error. Does not say whether the pipeline short-circuited at a known point. |

### Actions

| Action | Meaning |
|---|---|
| record | Write a trace row (Workflow, Node, Generation or turn record) to quvi-data DB. |
| issue | Mint a turn's workflowId. |
| establish | Create the Workflow under a workflowId, or continue it when it already exists. |
| read | What a reader of the trace concludes from the record. |
| mark | Attach a marker to a turn. |
| open | Let a viewer see a turn's output. |
| link | Tie a recorded call to the turn it reads or targets, so that turn's trace reaches it. |
| show | Put a record where a screen or tool lists it. |
| count | Show the summary counts with the Trace list. |
| filter | Narrow the Trace list. |
| scope | Decide the Universe a row belongs to for every scope check on it. |
| clamp | Cut a value down to its cap. |

### Other terms

- **Session**: one user's conversation session; groups many Workflows; owned by quvi-data DB.
- **Workflow**: the processing unit for one user question (one turn); owned by quvi-data DB. The nodes a turn
  runs itself accumulate under one workflowId as one Workflow.
- **workflowId**: the Workflow's identifier, a UUID. Its issuer depends on the entry path (TR-C1).
- **Node**: one step of a Workflow (single responsibility); owned by quvi-data DB. Every agent step is this one
  entity, told apart by node name (QUVI_BOT, PROSPECTOR, ORCHESTRATOR, LABEL, …).
  Old execution records also hold rows of nodes that no longer run (`classifyIntent`, `killjoy`, `respondent`,
  `nodataRespondent`, and the report workflow's `customReportGenerate`, `customReportRefine`); the Trace shows
  them under their own names. The documents, chosen elements and broken-screen samples those report turns left are not
  shown: utterance detail points at the report a turn made or acted on, and the report itself is read where it was
  made (ADR
  [83buhx](../adr/83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)).
- **turn record**: what one execution attempt of a turn leaves that is not a step (TR-I23). There are two: the
  assembly record (TR-I5) and the turn-end state checkpoint (the basis for restoring on resume).
- **assembly record**: how one execution attempt of a turn was assembled (TR-I5); a turn record.
- **Support Call**: one LLM call made outside any turn's own nodes that has no turn to hang on (utterance rewrite and its
  adversary, starter harvest, Document description). It is a Workflow of its own with one Node and one
  Generation, and it is not a question (TR-I21). A call that reads a finished turn (label review) is not one: it is a Node
  of that turn.
- **Generation**: one LLM call inside a Node; owned by quvi-data DB. Holds prompt, response, token usage and model. A retry
  adds a new Generation under the same Node.
  The agent's workflow trace tool (TR-C8) names it *LLM call* and returns its prompt and output separately; that is
  the tool's surface name, not a second entity.
- **message**: the record of one utterance shown to the user (user input / agent response); owned by core (CV-I8).
- **workflow list**: the step before the workflow trace — filter utterances by user, period, terminal state, review signal
  and entry type to get their workflowIds (TR-C7). A trace answers "what happened in this utterance"; the list answers
  "which utterance to look at".
- **workflow trace**: the context of the key steps one turn went through (prompt and messages received, LLM response),
  read by workflowId (TR-C8). The first place to look into a test failure. A process log says "what blew up at time T";
  a trace says "what the agent decided".
- **Log**: quvi-data's text log, hung on a Workflow. Its intent is out of scope (§6, Open questions).
- **entry path**: how a turn starts.
- **marker**: a sign on a turn that it is worth a second look, kept apart from its status (TR-I6).
- **utterance**: one user question as the Trace screen lists it.
- **execution overview**: a turn's run as the Trace screen shows it.

## 3. Invariants

#### TR-I1 · The four layers accumulate one way, 1:N
- **Applies to**: every trace row
- **Rule**:
  - Session (1) → (N) Workflow → (N) Node → (N) Generation. Messages also hang 1:N on the Session.
  - exactly one Workflow per user question; no multi-question Workflow.
  - exactly one Node per responsibility; a Node never bundles several steps.
  - a Generation is one LLM call. A node-level retry (the node runs again after a transient response error) is a new
    Generation; a resend of a failed call after a wait (LLM-I12) stays inside the one Generation, so its start time
    spans the attempts and the failed attempts leave no Generation of their own.
- **Why**: without one responsibility per layer, "which call of which step" breaks in trace lookup, and a
  multi-question Workflow blurs the call unit so cancel, retry and retention all collapse.

<!-- generated: spec-links — do not edit -->
- **Code**: `WorkflowService#initializeWorkflow` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/WorkflowRecorder.java`
- **Tests**: none
<!-- /generated -->

#### TR-I2 · workflowId is a turn's single identifier, issued by the turn's entrant
- **Applies to**: every turn
- **Rule**: a turn has exactly one workflowId. Who issues it depends on the entry path (TR-C1); every path ends in the
  same quvi-data Workflow row, so trace lookup is the same.
- **Why**: the entrant knows whose intent starts the turn, so it is the one that issues; and one row per turn keeps a
  turn under one name wherever it is read.

<!-- generated: spec-links — do not edit -->
- **Code**: `WorkflowService#initializeWorkflow`
- **Tests**: none
<!-- /generated -->

#### TR-I3 · The four layers are owned by quvi-data DB alone; web_quvi has no trace entity
- **Applies to**: Session, Workflow, Node, Generation
- **Rule**: quvi-data DB is their single source of truth. The web entry layer only consumes them when a screen expands the
  trace. Messages are not trace entities; their owner is set by CV-I8.
- **Why**: the trace lifecycle (waiting / resume / dispatch) is consistent only where the executing process is, and
  the agents run in quvi-data. Separate ID schemes on both sides would leave one execution under two names.

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceReadService` · `quvi-data/src/main/java/com/daquv/quvi/entity/Workflow.java`
- **Tests**: none
<!-- /generated -->

#### TR-I4 · The durable record of an agent run is the 4-layer trace
- **Applies to**: every agent execution, on every entry channel
- **Rule**: it is recorded in quvi-data DB as Workflow / Node / Generation. Generation holds prompt, response and token usage,
  so "what happened" is durable independently of the channel and is read in the admin history view. No channel keeps
  progress on the filesystem.
- **See**: TR-I1 · TR-I3
- **Why**: admin debugging and history must work whatever the channel, so the durable owner is the trace. For a
  multi-tenant server, DB costs less to run than the filesystem (Claude Code's local filesystem resume is a
  single-user CLI design).

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeService` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/WorkflowRecorder.java`
- **Tests**: none
<!-- /generated -->

#### TR-I5 · A turn's assembly is recorded on its Workflow, one assembly record per attempt
- **Applies to**: every agent turn
- **Rule**:
  - a Node row exists only when a node actually runs, so a missing row alone collapses distinct causes: an optional
    node turned off in configuration, skipped by a runtime guard, never injected by the entry path, or an assembly
    defect. The assembly record is the baseline that tells them apart from the record alone.
  - it is a turn record (TR-I23).
  - one record per execution attempt, written twice: created after assembly, before execution, with its assembly time,
    and overwritten when the turn ends. It does not ride on the turn-end state checkpoint, which only successful turns
    write, because failed turns need it most.
  - a resume runs again under the same workflowId and writes another assembly record.
  - contents: `_schema`, `entryType`, `sessionMode`, `assembledNodes[]` (per node `type`,
    `promptPresent`, `systemPromptPresent`, `toolCount`), `customContext` (the names of the custom memories
    that loaded by owner, the skill candidates, and the skills pulled in with the `Skill` tool in order; written only at
    the end flush, since custom context is resolved inside node execution — ACC-C15). It extends without a schema
    change. A shape change raises `_schema`; an added key does not, and readers ignore keys they do not know. An unknown
    version means giving up the interpretation, not a failure.
  - best-effort: a failure to record the assembly leaves a warn log and never blocks the turn.
- **Why**: a node once failed to run while the answer came out normally, and no record could later say which node. The
  lenient skip is policy (PL-I7), so instead of reversing it the firing is made to leave a trace. Changing the response
  contract or adding a startup self-check would change an external contract or reverse policy; reusing the existing
  record layer answers the same question with the least surface. An observer must never threaten the run it observes.


<!-- generated: spec-links — do not edit -->
- **Code**: `TurnAssemblyRecord` · `TurnAssemblyRecord#begin` · `TurnAssemblyRecord#rewrite`
- **Tests**: `WorkflowSignalRecorderTest`
<!-- /generated -->

#### TR-I6 · "Worth a second look" is a marker apart from the status
- **Applies to**: every turn shown in the Trace list
- **Rule**:
  - the status only says the turn did not blow up, which leaks both ways: almost every wrong answer ends `completed`,
    and inside `error` "short-circuited where the pipeline knew to" and "just blew up" are not told apart. Markers fill
    both.
  - markers read only what is already recorded: the result row count and the SQL attempt list.
  - each marker has a name of its own: the number of times the statement was rewritten, the fact that a statement was
    blocked before the execution round-trip, the fact that the user edited and saved the statement. **Those names are
    never changed**: renaming drops old turns' markers from the screen, which is
    indistinguishable from "it never happened".
  - a turn with no marker has no marker value at all, not an empty value.
  - markers are frozen once at turn end, plus signals that arrive after it (the user editing and saving or registering
    the statement, from the signal ledger, `suggestion.md`). Both are shown as the turn's markers but are not stored in the same place;
    the later ones had not happened at freezing time.
  - a marker is selection, not judgment: none says the answer is wrong, and none moves any state (same reason as
    SG-I16).
- **See**: TR-I8 (counts)
- **Why**: at company scale the list is too long to scan, and its value comes from "what to look at first". Folding
  markers into the status (say, 0 rows as `error`) merges failed runs and empty answers so neither can be counted. A new
  status word splits the counts. An empty value would make "marked only" no
  longer a matter of the value existing, and both that filter and TR-I8's counts would be wrong. Computing markers at
  query time puts dozens of body parses on one page; freezing the late signals too would mean the freezing moment never
  comes.

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceQueryRepository#appendSignal` · `TraceReadService#signalsOf` · `WorkflowSignalRecorder`
- **Tests**: `WorkflowSignalRecorderTest`
<!-- /generated -->

#### TR-I7 · A turn's output opens under the same scope check as its execution overview
- **When**: a viewer asks for a turn's output: the statements it ran, its result tables, the answer the user received
- **If all**:
  - the viewer passes the scope check that opens that turn's execution overview
- **Then**: open the output; tables carry only their head, never every row
- **Otherwise**: do not open it
- **Why**: if the output's reading scope were looser than the overview's, blocking the overview would mean nothing:
  another Universe's answers and data could be read sentence by sentence. Two readings of one target with different
  rulers let the wider one void the narrower; the scope check is one per target, not one per reading.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultStorageService#verifyAccess` · `TraceReadService#authorizeWorkflow` · `TraceReadService#workflowResult` · `TurnUniverseResolver#answeredWhere` · `TurnUniverseResolver#universeOf`
- **Tests**: `GetWorkflowTraceScreenViewsTest` · `TraceReadServiceAccessTest` · `TurnRowsUniverseScopeTest`
<!-- /generated -->

#### TR-I22 · One rule decides who can see a turn
- **When**: any surface opens a turn or points at one on behalf of a viewer: the Trace screens, a turn's output, a
  report that names a turn, a VOC that points at one
- **If any**:
  - the viewer is the person the turn answered
  - the viewer is a System Admin, wherever it stands (TR-I16)
  - the viewer holds a role that reads other people's turns **and** stands in the Universe the turn answered in (TR-I9)
- **Then**: open it, or let the surface point at it
- **Otherwise**: do not open it, and do not point at it
- **Why**: a surface that decides for itself lets a turn one surface blocks open through another, and a turn the viewer
  cannot read still carries its marker back to them once it is pointed at. One rule, asked by every surface, keeps the
  boundary the same everywhere; System Admin is the one role that crosses it, by role, everywhere at once (TR-I16).

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#requireVisibleTurn` · `IssueRecorder#readersSee` · `IssueService#canPointAt` · `TraceReadService#authorizeWorkflow` · `TraceReadService#listScope` · `TurnAccess#canSee` · `TurnAccess#readersIn` · `TurnAccess#readsEveryUniverse` · `TurnAccess#requireVisible`
- **Tests**: `IssueTraceLinkPointsOnlyAtVisibleTurnTest` · `ListWorkflowsTraceViewsTest` · `TraceReadServiceAccessTest` · `TurnAccessTest` · `TurnRowsUniverseScopeTest`
<!-- /generated -->

#### TR-I8 · The Trace opens on counts, and the counts never filter the list
- **Applies to**: the default Trace entry
- **Rule**:
  - the person sees the counts on entering, answering "is something piling up now". The list itself filters nothing by
    default; only the person choosing a summary number makes it the list's filter.
  - "a window with no utterances" and "utterances with 0 errors" are different facts and never drawn as the same 0.
    A 0 is never hidden.
  - failure and marker counts overlap (TR-I6), so they are never summed: a sum inflates, and subtracting the overlap
    hides the turns that are both.
- **See**: TR-I15 (window) · TR-I16 (Universe)
- **Why**: while discovery is bound to a person's scanning speed, the missed share grows with the user count. A default
  failure list would make an empty screen the normal state, so a healthy system looks broken. A filtered list loses its
  denominator (5 of 87, or 5 of 5?) and makes everyone who came for something else (VOC tracking, user search) undo the
  filter. A hidden 0 makes "checked, and 0" equal "not looked at"; quiet hours and a stalled system must differ. The
  summary also gives a later threshold alert (push) its formula without defining a new one.

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceReadService#summary`
- **Tests**: none
<!-- /generated -->

#### TR-I9 · An utterance's Universe is the Universe the turn answered in
- **Applies to**: utterances and sessions, at every scope check: list, counts, opening detail, the analysis evidence
  screen
- **Evaluation**: first matching row, top to bottom

| # | Condition | scope |
|---|---|---|
| 1 | the row carries a Universe (stamped at creation: the assignment then, else the deployment default) | that Universe |
| 2 | the row's session carries a Universe | the session's Universe |
| 3 | the turn's analysis evidence record carries a Universe (a turn answered with SQL) | that Universe |
| 4 | otherwise | the asker's current assignment |

- **Also**:
  - rows 2–4 serve only rows written before v2.16.0, and every check uses the same order.
  - after a reassignment, past utterances stay with the old Universe's operators; only later ones go to the new one.
  - a session takes no new turn in another Universe (CV-I14), so a session is answered in one Universe. A session
    written before that rule may hold utterances answered in different Universes; it stands in both Universes' session
    lists. In its detail an operator sees only the utterances answered in their own Universe; the first question only
    the operators of the Universe that opened the session see. A System Admin sees all of it (TR-I16).
- **Why**: scoping by current assignment would move an account's past utterances to the new Universe when the account
  moves, though the data they read and the Semantic Layer they answered from were the old Universe's. A different
  ruler per check leaves rows listed but unopenable, or one screen's question and answer counts covering different
  scopes. Old rows are not backfilled by changeset because that would correct deployed rows (DL-I3).

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceQueryRepository#appendSessionUniverse` · `TraceQueryRepository#appendWorkflowUniverse` · `TraceReadService#sessionDetail` · `TraceReadService#universeOf`
- **Tests**: `TraceQueryRepositoryTest` · `TraceReadServiceAccessTest`
<!-- /generated -->

#### TR-I15 · The summary window is relative, and what it says is what it counted
- **Applies to**: the window value of the Trace summary (TR-I8)
- **Evaluation**: first matching row, top to bottom

| # | Condition | count |
|---|---|---|
| 1 | the value cannot be read | over the default window, silently |
| 2 | the value is over the cap | over the cap; clamp the shown label too, never reject |
| 3 | otherwise | over the given value |

- **Also**:
  - the window is relative; the list filter's start and end are absolute. **One value never carries both axes.**
  - the default window is 10 minutes; any value up to the cap is accepted.
- **Why**: an absolute window freezes on refresh and makes a shared link point to the past. Operating rhythm differs per
  deployment. If the window shown and the window counted differ, nobody trusts the number; a typo that blanked the
  screen would look like "a quiet 10 minutes".

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceReadService#summary` · `TraceWindow`
- **Tests**: `TraceWindowTest`
<!-- /generated -->

#### TR-I16 · A Universe chosen by the request is ignored
- **Applies to**: a Trace list, summary or analysis evidence request that names a Universe
- **Rule**: ignore it. A System Admin reads every Universe's turns wherever it stands — list, counts, detail, a
  session and its conversation; every other viewer reads in the Universe they stand in. Turns are customer data, so a
  viewer bound to a Universe never reaches another by naming it (AR-I1). The analysis evidence screen stays in the
  Universe the System Admin stands in: it gathers evidence for one Universe's Semantic Layer item.
- **Why**: otherwise the scope check moves into a request parameter (the reason of TR-I7). A System Admin answers for
  the deployment as a whole, so it reviews every Universe's turns in one place instead of moving itself from one
  Universe to the next (as with Issues, ISS-I1). Evidence for an item stays in its Universe because another Universe's
  item of the same name would mix in.

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceReadService#listScope` · `TraceReadService#readScope` · `TraceReadService#sessionDetail` · `TraceReadService#summary`
- **Tests**: `TraceReadServiceAccessTest`
<!-- /generated -->

#### TR-I17 · A Generation's input is stored by field, and a field's text is masked before it is stored
- **Applies to**: every Generation row written for an LLM call
- **Rule**:
  - the input is recorded as separate fields of the Generation, not as one formatted text: system prompt, messages
    (role, content, tool calls, tool call id), tool definitions, tool choice and response format. The output stays one
    JSON field. A reader gets a field without parsing a text; the formatted text ("the whole prompt") is made from the
    fields when someone asks for it.
  - **every string value passes the turn's Masking before the fields are serialized**, never after. A value that
    contains a quote or a line break is escaped inside JSON, so a replacement run on the serialized text misses it and
    the original stays in the record.
  - rows written before this rule hold the formatted text alone. They stay readable: a reader falls back to splitting
    that text by its section markers and says so (`legacy`), because the message boundaries of a split text are a
    guess. Nothing rewrites those rows.
  - the tool choice lives in a column of the Generation's row. The other fields are `text_store` rows, whose field
    name is at most 30 characters; adding such a field needs no schema change.
  - messages are the input as the model received it, so a Generation inside a loop repeats the earlier messages. A
    reader may leave out the leading messages that are identical to the previous Generation of the same loop, and must
    say how many it left out.
  - quring stores a Generation's messages and tool definitions once per turn: a later Generation of the same turn records
    only what differs from the one before it, and reading it gives back every field with the same text as if it had been
    stored whole. It refers only to a Generation of its own turn, because retention deletes by turn; a turn's first
    Generation is stored whole. If a Generation it refers to is missing, the read fails; it never returns a partial
    input as a whole one. Generations stored whole before this stay readable and are not rewritten.
- **See**: TR-I4 · TR-I1
- **Why**: the writer already holds the input as objects; formatting it into a text and parsing the text back is a
  round trip that has to be kept in step in three places (formatter, two parsers) and fails on a tool result that
  contains a marker line. The people who read a trace look at the parts that change per call (messages, tool calls,
  output) and rarely at the system prompt and tool definitions that repeat; one text forces them to search for the
  section each time. Storing the repeated part at every call makes the records of one turn grow with the square of its
  calls.

<!-- generated: spec-links — do not edit -->
- **Code**: `GenerationInput` · `WorkflowTraceReader#viewOf` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/GenerationInput.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/WorkflowRecorder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/GenerationInputDelta.java`
- **Tests**: none
<!-- /generated -->

#### TR-I18 · A sub-run hangs under the turn that started it, and an unrecorded turn stands alone
- **Applies to**: a Workflow that another Workflow started and every Trace list and detail that shows it
- **Rule**:
  - the **caller** that starts the child names the parent, and it is recorded on the **child** when the child's own Workflow record is created: the parent's workflowId, kept with that record. It is never a tool argument — arguments are what the model fills.
  - a sub-run has one parent, fixed when it is created: a resumed turn keeps the parent it was created with, and a later change to the child's state never overwrites it.
  - the parent is an opaque value that quvi-data need not know: it is not checked for existence. When it does name a turn in quvi-data, that turn must belong to the caller — otherwise a caller could claim another person's turn and inflate its counts — and a value that does not qualify, or is not 1–255 visible ASCII characters, is ignored, leaving the child without a parent. Recording the parent never fails the question.
  - a parent's sub-runs are found by the parent's id, so finding them does not grow with the history or depend on the parent's state.
  - sub-runs recorded before parents were kept with the Workflow record are carried over once at startup, before quvi-data takes requests (DEP-D13): the first start after the change is longer by the time it takes to read the old records, and refuses requests meanwhile. A parent already recorded is never overwritten. In a deployment where an instance of the earlier version keeps serving after the carry-over, a sub-run that the old instance records stands as a turn of its own, while its detail does not link to a parent. A deployment that stops every instance before starting the new ones never has this.
  - the Trace list lists as turns of their own only the turns **without** a parent that is a turn in quvi-data; a sub-run is reached through its parent, not listed as a turn of its own, and paging counts top-level turns.
  - a turn whose parent is absent or is not a turn in quvi-data stands as a top-level turn as it always did: a direct MCP call, a turn whose parent was never recorded, and a sub-run of an outside caller's turn. There is nothing to fill those from, so they never appear under a parent, and the detail of a sub-run links to its parent only when the parent is a turn in quvi-data.
  - a sub-run is read under the same scope check as any other turn: being allowed to open the parent does not open the child. A child the requester cannot open is left out of the parent's children.
  - the detail of a parent lists its sub-runs, and the detail of a sub-run links back to its parent.
  - a parent's timeline shows each sub-run within the step that was running when the sub-run started, its steps timed on the **parent's** clock (both are absolute times); the sub-run's own detail is reachable from it. A sub-run that cannot be read, or that started while no step was running, is left out of the timeline, not out of the parent's detail.
  - filters and sort apply to top-level turns only: a sub-run is found through its parent, not by its own question.
- **See**: TR-I2 · TR-I7 · TR-I8
- **Why**: a sub-run is one step of its parent's turn, but it is a Workflow with its own row, so the list showed one question as several unrelated turns. Recording the link where the spawn happens is exact; reading it back out of the tool's result text breaks silently whenever that text changes shape. The counts in the summary (TR-I8) still count every Workflow row, so a summary of N turns can show fewer than N top-level rows.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `ParentWorkflowIdBackfillMigrationTest` · `TraceReadingTest` · `WorkflowParentOnCreateTest` · `WorkflowSpawnRecorderTest`
<!-- /generated -->

#### TR-I19 · A turn that ends in error keeps why, never the exception's raw text
- **Applies to**: a turn whose status ends `error`, and the Trace list and detail that show it
- **Rule**:
  - the turn's end records its **cause**: a category and the sentence the person was shown, with the error ID when
    there is one (SS-I8). It is kept in columns of the turn's own row.
  - the categories: LLM provider failures by kind (authentication, rate limit, timeout, connection, input too long,
    any other), an LLM response still empty after the node's retries, DB connection failure and inactive DB
    connection, the database refusing the SQL, a request for user action, a failure the Agent caught and answered
    with its own sentence, and otherwise unexpected. A category name is stored, so it is never renamed; a screen shows
    a name it does not know as the name itself.
  - the category is the same whether the failure left an exception or a node folded it into the answer sentence.
  - the exception's raw text and stack are never recorded here; they stay in the generation record and the log, joined
    by the error ID.
  - the Trace list and the detail both show the cause with the error status.
  - a turn from before this record, or whose record failed to write, shows as `error` with no cause. Writing the record
    never holds up the turn's status change.
- **See**: SS-I8 · SS-I9 · TR-I4
- **Why**: the status `error` says only that something broke, so an inquiry meant opening node after node to find out
  what. Reading the cause from the list answers most of them at once. The raw text stays off every surface a customer
  can reach (SS-I9) and stays one grep away for the operator.

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceReadService` · `WorkflowFailure` · `WorkflowService#recordFailure` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmErrorNotice.java`
- **Tests**: `OrphanTurnRecordsItsCauseTest` · `WorkflowFailureTest`
<!-- /generated -->

#### TR-I20 · The Trace search also finds a row by its ID
- **Applies to**: the Trace list's search, for turns and for sessions
- **Rule**: a term matches a row whose question contains it (any case) **or** whose workflowId (turns) or sessionId
  (sessions) begins with it (exact case, surrounding blanks ignored).
- **See**: SS-I8
- **Why**: the error ID a person reports is most often the turn's workflowId, and an operator pastes it where they
  search. Matching the start in exact case keeps the ID match on the key's index.

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceQueryRepository#appendQuestion`
- **Tests**: `TraceQueryRepositoryTest`
<!-- /generated -->

#### TR-I21 · An LLM call outside a turn's nodes is recorded — as a Node of the turn it reads, otherwise as a Support Call
- **Applies to**: every LLM call that is not made by a turn's own nodes
- **Evaluation**: first matching row, top to bottom

| # | Condition | record | link | show |
|---|---|---|---|---|
| 1 | the call is a connectivity check | no | — | — |
| 2 | the call runs after a turn ended, reading that turn | yes, as a Node of that turn | it is the turn's own Node | in that turn's detail, outside its elapsed time and tokens |
| 3 | the call targets one finished turn, which does not know of it | yes, as a Support Call | yes, as **about** | in that turn's detail, and its own detail links back |
| 4 | otherwise | yes, as a Support Call | no | on no list screen; the operator agent's Workflow list finds it by its type |

- **Also**: a Node of row 2 stays out of the turn's own readings — its elapsed time, its tokens, and the "a Node is still
  active under a terminal Workflow" mark. It is told apart by its name, not by its start time, because the
  call starts just before the turn ends and may end before it. A failure of the call marks that Node as errored and never
  the turn's Workflow. Its stored state is empty, so a resume never reads it as the turn's checkpoint.
- **See**: TR-I8 · TR-I17 · TR-I18
- **Why**: a call that bypasses the node layer leaves no Generation, so its judgment (what it read, what it answered) survives
  only in a server log that a restart or another instance hides. Row 1 stays unrecorded on purpose: a connectivity check is not a
  conversation. Row 2 joins the turn it reads
  so that the one trace an operator or the agent opens for that turn already holds the judgment; the turn's own readings
  exclude it because it is not part of what the user waited for. A Support Call is not a question, so it is not a turn row of
  the Trace list and is not counted as a user's query; the summary counts (TR-I8) leave it out. Recording never fails the
  call, and the call never waits for it.

<!-- generated: spec-links — do not edit -->
- **Code**: `SupportCallRecorder#record` · `TraceQueryRepository#findWorkflows` · `TraceReadService#supportCallsOf`
- **Tests**: `GetWorkflowTraceMarksAfterTurnNodesTest`
<!-- /generated -->

#### TR-I23 · What a turn records that is not a step is kept on its Workflow, never as a Node row
- **Applies to**: every turn record: the assembly record and the turn-end state checkpoint
- **Rule**:
  - a Node row is a step that ran. A turn record is kept on the turn's Workflow with its record time; it has no
    status, no duration and no Generation, and no reader of steps sees it.
  - its length grows with what it names, so it lives in the split text store owned by the Workflow (DL-I20).
  - a resume writes another of each kind under the same workflowId. A reader of one attempt takes the latest by
    record time.
  - the Trace detail shows turn records apart from the steps, hidden until asked for, and opens each under the same
    scope check and masking as a step's state (TR-I7).
- **Why**: how a run was assembled and where it stood at its end are attributes of the run, not steps
  of it. Kept as Node rows, every reader of steps had to filter them out by name, and one that forgot drew a record as a
  step, made a record the owner of an SQL attempt, or restored a record as a step's state.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeService#loadLatestState` · `NodeService#saveFinalState` · `TraceReadService#record` · `TurnRecordRowsMigration` · `TurnRecords` · `TurnRecords#append` · `WorkflowTraceReader#recordForDisplay`
- **Tests**: `GetWorkflowTraceRetrievalTest` · `TraceBodyMaskValuesTest` · `TurnRecordRowsMigrationTest`
<!-- /generated -->

## 4. Contracts

#### TR-C1 · Who issues the workflowId
- **Applies to**: the start of every turn
- **Evaluation**: first matching row, top to bottom

| # | Condition | issue | establish |
|---|---|---|---|
| 1 | an explicit entry point inside quvi-data (an Eval run) | that entry point, with the caller's standing | yes |
| 2 | otherwise | no | no |

- **Also**: the standing to issue belongs to explicit entry points only, which need not sit outside quvi-data. Paths that
  are not entries (post-processing, async helpers, scheduled jobs that act for no one) fall to row 2. A name used to group one execution
  is not issuance: what establishes no workflow is outside this contract.
- **See**: TR-I2
- **Why**: the turn's entrant issues; if something that is no entry issued, nobody could tell whose intent
  started the trace.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### TR-C3 · quvi-data creates Node and Generation
- **Applies to**: every Node and Generation
- **Rule**: quvi-data records them; no client creates a Node or Generation.
- **Why**: the durable record must not depend on which channel is attached (TR-I4).

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeService`
- **Tests**: none
<!-- /generated -->

#### TR-C5 · Conversation retention
- **Applies to**: threads with their turns and messages, and the trace of a person's inquiry turn, once older than the deployment's retention period
- **Rule**: a deployment sets how many days conversation records are kept. The default is 0, which keeps every record forever. With a positive period:
  - a thread is deleted whole once nothing in it falls inside the period: its start and end, its turns and its messages. Its turns go with their nodes, generation calls, results and background progress; its messages go with their text; then the thread itself. A thread that continues is kept entire, old turns included.
  - a person's inquiry turn that belongs to no thread, and the turns it started, are deleted once older than the period.
  - an inquiry line of the inquiry-purpose record (an ExecuteSql run or a result download, IP-I8 · IP-I9) is deleted once older than the period, declared or not.
  - an inquiry-purpose choice older than the period is deleted once no remaining turn and no remaining inquiry line points at it (IP-I3).
  - one instance runs the purge at a time, in time-bounded steps; what is left is taken in the next run. A run that deleted anything leaves one Audit Log line (Actor "conversation-retention", Action `conversation.purge`; the Target is the cut-off time and the request summary the counts).
  - quring keeps the same period under its own setting (default 0) and holds the same rule over its own records: a conversation goes whole once nothing in it (start, end, turns, events, participants) falls inside the period and no turn of it is running — with its turns, steps, model calls and texts, events, participants, turn tokens and confirmations — and a conversation that continues is kept entire. The period is set in the deployment's environment and in conversation behind a confirmation card (a value saved in conversation stands over the environment), through one service. One instance runs the purge at a time, and a run that deleted anything leaves one Audit Log line (Actor "conversation-retention", Action `conversation.purge`). A room people talk in is not a conversation here: its messages have their own period (MSG-I2). quring's notifications, Audit Log, workspace files and sandbox keep their own retention.
- **Also**: nothing else is deleted here. Agent and test entry turns are not decided by this card, and a record that points at a deleted turn (saved SQL, reports, detections, feedback signals) is kept; its pointer then leads nowhere.
- **Why**: customers must keep query records for a fixed number of years and must be able to show that the period is a setting; but records never reclaimed grow without bound. The default stays forever because an unset period must never destroy evidence. The unit is the whole thread so a conversation is never shown with its middle gone, and a thread still in use is never cut.
- **See**: AU-C10 · IP-I3

<!-- generated: spec-links — do not edit -->
- **Code**: `ConversationRetentionScheduler#purgeBefore` · `ConversationRetentionScheduler#purgeExpired` · `WorkflowDataEraser`
- **Tests**: `ConversationRetentionTest`
<!-- /generated -->

#### TR-C7 · The workflow list returns coordinates, not bodies
- **Applies to**: the workflow list tool (ListWorkflows)
- **Rule**: filters utterances by user, period, terminal state, entry type and conversation (one session, matched
  exactly; with no period given the window is the longest one, since a conversation runs over days) and analysis intent (the
  judgment left on a finished turn, DN-I12: `analysis` or `not_analysis`; a turn with no judgment matches none, not even
  "not an analysis") and one Semantic Layer item (a semantic table, Expression or Join, optionally only where an answer's
  SQL used it or only where none did: the answers whose per-item analysis evidence records carry it, as recorded then, so
  an item renamed or deleted since is found under its old name — SLR-C26, SLR-C27; an answer a delegated question gave is
  found as the row that delegated it; with no period given there is no window, since "was it ever used" has none), and
  returns
  `{workflowId, userId,
  workflowType, time, terminal state, truncated question}` with the total match count. No body (prompt, messages, SQL,
  result): the list's size must not grow with utterance bodies; that is the trace's job. The visible range is the
  operator console's utterance history (TR-I16, TR-I22): an operator whose role reads others' utterances sees the
  Universe they stand in, a System Admin included; one with no Universe sees nothing.
  - **A row also carries** why an error turn failed (its category and the words the person got), a mark when a VOC was
    filed on it (only where the browser channel is on and the person reads VOCs), and its question whole up to a bound the
    caller names. The list sorts by time, end, user, type or status, can take one user exactly, one entry kind or one
    question group of the Statistics, and a window is at most 90 days: an earlier start is moved up and the response says so.
  - **The same tool reads what the Trace screens' lists and counts read**, each as the screen's own request answers for the
    same person, under the same visible range: the list of Sessions (filtered by user, first question, start and status,
    sorted, a page at a time), one Session with its utterances and which of them have a VOC, a Session's messages as the
    browser channel showed them (a retracted one kept and marked; refused where that channel is off), and the counts of
    utterances over a window (all, in error, with a signal: a count that narrows no list). A long answer is cut and read on
    from the point the response names.
- **See**: TR-C8 · TR-I16 · TR-I22
- **Why**: if the screen and the agent saw different utterance sets, whoever reconciles them would be making a third
  judgment. The screens read through the agent's tool, so there is no read the screen has and the agent lacks.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListWorkflowsHandler` · `TraceQueryRepository#findWorkflows` · `TraceReadService#listWorkflowsForAgent` · `WorkflowSessionViews`
- **Tests**: `ListWorkflowsFilterContractTest` · `ListWorkflowsThinPayloadTest` · `ListWorkflowsTraceViewsTest` · `TraceReadServiceAccessTest`
<!-- /generated -->

#### TR-C8 · The workflow trace shows every recorded Node and Generation, read by a share of the read window, under the list's Universe check
- **Applies to**: the workflow trace tool (GetWorkflowTrace)
- **Rule**:
  - **by workflowId alone it returns coordinates, not bodies**: **every Node the run recorded, in start order, and every
    Generation under each** (the tool calls it an *LLM call*: one name for the tool surface, the entity stays
    Generation), whatever the Node's name, with status and token use,
    plus the per-segment timings and every SQL attempt. Nothing is picked by name and nothing is shortened because it
    repeats: a Node a tool-calling loop recorded is stored with its tool name, as "quviBot - EditContext", so a name
    filter matches by base, and each of its Generations is listed. The caller reads where to look before
    choosing what to read, and the response says the bodies are not in it.
  - **bodies come when the caller passes any read argument** (Node, LLM calls, which part, prompt narrowing, output
    fields, or a continuation point); a read that names no Node or LLM call covers all of them. Each call is returned
    as a *prompt* (what was sent) and an *output* (what the model answered), and the caller may ask for either alone.
  - a Generation carries its input as fields (TR-I17) — returned under `prompt` — and its output. By default the
    messages are those new since the previous Generation of the same loop, with the count of identical leading
    messages left out; the caller can ask for all messages or none, or only the roles it names. The parts that repeat (system prompt, tool definitions) are
    summarized — size, whether unchanged, which tools were added or removed since the previous call — and their text
    is returned when asked. A Generation says whether it was stored by field or split back from an old text.
  - **narrowing is the caller's choice and never the trace's own**: a read returns everything it covers. The caller may
    pick LLM calls by id, which part (prompt or output), message roles, and which fields of the output; a message that stays keeps its original
    number, so a continuation reads the same positions with or without the filter. A value that names nothing this
    read covers (an LLM call outside the Nodes read, a role or field that does not exist) or contradicts another
    (roles with no messages, a prompt narrowing with the prompt left out) is rejected, never dropped silently.
  - **how much one call carries is a share of the read window (SBX-C4)**, not a count of Nodes: items (system prompt,
    tool definitions, each message, output) are taken in order until the next would not fit, and the response gives the
    continuation point (`next`, null once everything is read) that the caller passes back as `resume`. A message or
    system prompt that alone exceeds the share is cut inside, and the response says which characters came back, so no
    character is out of reach. An argument out of range is rejected with the rule it broke, never adjusted: a
    continuation that was adjusted would re-read or skip text while looking complete.
  - the first call of a read also lists every Node and its Generations (`index`, coordinates only) and carries the
    per-segment timings and every SQL attempt; a call that continues does not repeat them.
  - it carries the utterance coordinates (who, when, which session, which entry, terminal state) in the list's
    vocabulary, so a caller arriving with only a workflowId need not ask whose it is.
  - **the same tool reads what the Workflow detail screen reads**, each as the screen's own request answers for the same
    person under the same check: the timeline (every Node with its times, status, whether it kept a state and its LLM
    calls; how the record reads: retries, the failure point, the Node each sub-run started under; the failure, parent,
    sub-runs, Support Calls, records, skipped Nodes and efforts), what the person got (the answer, every SQL tried with a
    preview of its rows, and the report the turn made or worked on), one Node's state, one record, one LLM call's whole
    prompt or its fields with what changed since the previous call, and the VOCs filed on the turn (refused where the
    browser channel is off). A long body is cut to a share of the read window and read on from the point the response names.
  - **these bodies leave the product through a model**, so a Masking Exception that shows original values does not apply to
    them, and an LLM call's text hides the values hidden from users from an operator too, as the default read of an LLM
    call does.
  - **the Universe check is the list's (TR-C7)**: knowing a workflowId does not open an utterance outside the Universe.
- **See**: TR-C7 · TR-I17 · TR-I21 · TR-I23
- **Why**: a trace read by an agent must not decide for the agent what is worth seeing: a Node hidden by rule (a name
  list, "only the last iteration") is a Node the agent cannot reason about. What is bounded is the amount in the
  conversation, so the read window bounds it and the caller reads on. If knowing a workflowId opened utterances outside
  the Universe, a Universe-bound list would mean nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `GenerationView` · `GetWorkflowTraceHandler` · `TraceReadService#authorizeWorkflowForAgent` · `WorkflowTraceViews`
- **Tests**: `GetWorkflowTraceCompactStepsTest` · `GetWorkflowTraceFiltersTest` · `GetWorkflowTracePagingTest` · `GetWorkflowTraceScopeTest` · `GetWorkflowTraceScreenViewsTest` · `GetWorkflowTraceShowsEveryNodeTest` · `TraceReadServiceAccessTest`
<!-- /generated -->

## 5. Intended asymmetries

#### TR-A1 · A turn's record has four layers but one owner
- **Applies to**: thread, turn, node, generation call, message
- **Rule**: all are owned by core (CV-I8). The screen keeps none of them; it fetches and renders them. Converting to
  the UI representation is still the screen's job: what moved to core is storage, not representation.
- **Why**: core is the trace lifecycle's single source of truth. Messages used to belong to the web entry layer: as a
  display conversion they sat naturally on the screen side, and core carried no UI serialization. That benefit still
  holds, but it rested on the web entry layer having storage, which it no longer has.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Retention of general user utterance traces**: the 4-layer history and messages are kept forever unless a
  deployment sets a retention period (TR-C5). The agent and test cleanup scheduler reaps only agent and test entry turns, decided by the entry classification stamped on the turn
  (`QUVI_BOT` / `BOT_TEST` / `EVAL`), never by an identifier prefix (a new prefix would slip through silently).
  Terminal turns are kept 7 days; turns that never reached a terminal status, 30 days. Reaping a turn also reaps its
  NL2SQL result store (NR-C22), so rows under the same workflowId do not pile up without a turn. Result store rows
  already left without a turn (from turns reaped before results were reaped with them) are reaped by a separate cleanup
  once a day old: no turn will read them.
- **Cleanup of agent and test entry turns**: policy is the item above; this spec covers only the
  entity that is the cleanup unit.
- **Log entity intent**: a Log has only workflow coordinates and a time; its body is split into the text store. Its
  exact responsibility and when it is created are to be settled.
- **Explicit end and timeout of a Session**: this spec defines only that a Session is one conversation session;
  end triggers and timeout are in CV-I9 / its Open questions.

## Appendix

### Open questions

- **Log entity responsibility**: when a Log is created, what is split into the text store, and who cleans it up. With
  only workflow coordinates and a time left, the record alone is ambiguous.
- **Session lifecycle**: a quvi-data Session has no automatic end besides an explicit one. Is endless persistence intended,
  or is a timeout missing? Linked to CV-I9 / its Open questions.
