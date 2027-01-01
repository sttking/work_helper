# Conversation — Business Intent

> ID prefix: CV
> Related: `web_integration.md` (the web entry, the consumer of the conversation), `nl2sql_runtime.md` (stored
>   results), `trace.md` (where a workflow sits in the 4-layer trace), `auth_and_roles.md` (session
>   owner and access).

## 1. Purpose / Why

A chat utterance a user sends **continues the earlier ones**: the same user talks across many turns in one thread. The
agent that answers needs the thread's earlier turns in its context for the meaning to be understood. This domain
persists that thread (the session), each turn's execution unit (the workflow) and each turn's messages. A turn is
**one workflowId**. The spec keeps anyone from silently merging the meanings of `sessionId` and `workflowId`, or
pulling conversation data back to web_quvi's chat part.

## 2. Vocabulary

### States

| State | Of | Meaning |
|---|---|---|
| closed | session | Ended by the user's explicit intent or by retention expiry (CV-I9). |
| deleted | session | Its owner deleted it (CV-I10). Kept; gone only from the owner's surfaces. |
| ACTIVE | workflow | Running. The initial state of a workflow that starts at once. |
| WAITING | workflow | Asking the user back and awaiting the answer. At most one per session (CV-I7). |
| COMPLETED | workflow | Ended normally. |
| ERROR | workflow | Ended by an error, or cleaned up as an orphan (CV-A6). |
| CANCELED | workflow | Ended by a stop or a withdrawal; CV-I6 tells the kinds apart. |
| retracted | message, turn | Withdrawn by a question edit (CV-I11). Kept; gone only from the next prompt context and the owner's screen. |

### Actions

| Action | Meaning |
|---|---|
| issue | Mint a new workflowId on the server and start a new workflow as ACTIVE. |
| resume | Continue a WAITING workflow under its workflowId (WAITING → ACTIVE). |
| cancel | End a workflow as CANCELED. |
| replace | Cancel-and-replace: cancel the session's ACTIVE or WAITING workflow and issue a new one. |
| fail | End an orphan ACTIVE workflow as ERROR. |
| create | Create a session for a `sessionId` not yet known. |
| continue | Attach the new turn to an existing session. |
| record | Append a message to the session. |
| include | Put a turn into the rebuilt conversation history. |
| hide | Set a session to deleted. |
| unlist | Leave a session out of its person's chat history list (`GET /sessions`), changing nothing else. |
| retract | Set messages and turns to retracted. |
| reject | Refuse a request with an explicit error. |

### Other terms

- **session**: one user's chat thread, spanning days to months of turns; identified by `sessionId`.
- **turn**: one user utterance plus one system response; the unit of progress in a session.
- **workflow**: an execution unit, identified by `workflowId`. A turn runs under one.
- **message**: one utterance record in a session: role (user/assistant), body and time. The body is the screen's
  display payload, serialized JSON: a list of display parts (text, tables, …), each tagged with its kind. Append-only
  (CV-I5); owned by core (CV-I8).
- **conversation history**: the session's turns in time order as a (user, assistant) sequence; the agent's prompt
  input. It is rebuilt from the turns' own records (CV-I6). Screen messages are for display only and never its source.
- **final answer**: a completed turn's response `text`, stored in its trace (CV-I8).
- **stopped turn**: a turn the user stopped: a stop request or a disconnect, while running or while asking back.
- **orphan turn**: a turn whose execution died and left it ACTIVE (CV-A6).
- **HTTP auth session**: the HTTP session holding browser login, carried as `JSESSIONID`. **A different identifier**
  from this domain's session; mind the name clash (§6).

## 3. Invariants

#### CV-I1 · `sessionId` and `workflowId` are different identifiers with different lifecycles
- **Applies to**: every request and response carrying either
- **Rule**: `sessionId` is per thread (long-lived, ended by the user's intent); `workflowId` is per turn (one user
  utterance = one workflow). Tens to hundreds of workflowIds accumulate under one sessionId. The two never take the same
  value and are always separate fields.
- **Why**: if their meanings mix, "does this message belong to this turn or somewhere in the thread" becomes ambiguous,
  and history lookup, the resume branch and trace all collapse.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService` · `Session`
- **Tests**: none
<!-- /generated -->

#### CV-I5 · Messages are append-only
- **Applies to**: every message
- **Rule**: UPDATE and DELETE of a message are undefined. When a user "edits" a question, the old utterance's body
  stays and the edited sentence is recorded as a new message; an edit's effect is a retraction mark, not a changed body
  (CV-I11).
- **Why**: conversation history is the material the agent understands meaning from. Silently changing a past message makes
  the same session's history mean different things at different times, and trace, debugging and reproducibility break.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatMessage` · `ChatRetractionService`
- **Tests**: none
<!-- /generated -->

#### CV-I6 · A session's conversation history is rebuilt from the turns' own records
- **Applies to**: each turn of the session when the agent rebuilds the conversation history a new turn continues, by `sessionId`
- **Evaluation**: first matching row, top to bottom

| # | Condition | include |
|---|---|---|
| 1 | the turn is retracted (CV-I11) | no |
| 2 | the turn is COMPLETED | yes: `inputQuestion` (user), then the final answer (assistant) if it has one |
| 3 | the turn is a stopped turn | yes: `inputQuestion`, with the fact that it was stopped in the answer's place |
| 4 | otherwise | no |

- **Also**:
  - row 4 covers ERROR, still-running turns, **and** CANCELED turns no person stopped (a waiting turn withdrawn by a
    new question, a turn replaced under CV-I7).
  - a turn retracted with its question kept (CV-I11) stands as its question alone: no ask-back Q/A or
    answer, and the next turn's conversation does not continue that turn's saved one.
  - **a turn with no answer stands as its question alone**; no empty assistant line, and leaving it out would drop the
    question.
  - the caller sends only `sessionId`, never history. Lookup by workflowId is the admin history view's contract: it lists
    turns by `sessionId` and expands one turn's node and generation tree by workflowId.
- **Why**: leaving out stopped turns makes what the user cut off vanish from the next turn. Including withdrawn
  or replaced turns as stopped reads a question the user never stopped as "stopped", and the LLM inherits both
  questions although the new one took the old one's place. The turns' own records are history's canonical data; a
  caller receiving it and sending it back is a pack → unpack → round trip of the same data, re-implemented by every
  caller (breaking with each new channel) and drifting from the real record. One source removes all three.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CV-I7 · At most one ACTIVE or WAITING workflow per session
- **When**: a new utterance arrives for a session
- **Evaluation**: first matching row, top to bottom

| # | Condition | resume | replace |
|---|---|---|---|
| 1 | the call names the WAITING workflow's workflowId | yes | no |
| 2 | the session has an ACTIVE **or** WAITING workflow | no | yes |
| 3 | otherwise | no | no; issue a new workflow |

- **Why**: a new utterance nearly always means "the previous response is no longer needed, or its answer merges into
  the new one". Two concurrent workflows put response order and result combination outside the user's intuition.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CV-I8 · Core alone owns threads, turns and messages
- **Applies to**: conversation persistence
- **Rule**:
  - the web entry layer persists none of them.
  - **thread and turn**: core is the single source of truth for waiting/resume, turn identifier issuance and execution
    history.
  - **message**: core owns persisting the screen messages a user was shown; the screen fetches them to draw again and
    keeps none. **They are stored in the shape shown, without the table rows**: a table keeps only which execution
    produced it, and the screen fetches it again from execution history. Core **does not interpret** that shape; it
    returns the screen's string as given.
  - **history**: when a turn completes and its response has `text`, core stores it as the final answer. An ask-back is waiting, not completion; a turn without `text` has no
    final answer. The turn's user utterance is already in execution history.
- **Why**: opening a past conversation is a real path, so restoring it must not fail, yet keeping one result set in two
  places makes two truths; referencing only the heavy part solves both. Because core does not interpret the shape, a
  change in presentation changes nothing in core. Turn text is already in execution history, so reading it directly
  gives one source without dual writes. Formerly the web entry layer assembled history from its own messages and sent
  it along, a round trip of core's own data that every multi-channel caller re-implemented with consistency trouble;
  rebuild cost is held down by newest-first per thread, a token budget cap and batch reads. Messages stayed in the web
  entry layer because they were screen output with one consumer, a judgment resting on that layer having storage. That
  premise is gone: the single consumer is still true, but keeping even one storage place keeps the storage connection,
  data model copy and schema-change owner with it.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatMessageController`
- **Tests**: `ChatMessageWriteOwnerTest`
<!-- /generated -->

#### CV-I9 · A session ends only by an explicit decision
- **Applies to**: session end
- **Rule**: a workflow ending (COMPLETED, ERROR, CANCELED) never ends its session. A session ends only when the user
  states the intent to end it **or** retention policy expires it.
- **Why**: users continue freely across turns in one thread. If one failed turn ended the thread, reconnect would break.

<!-- generated: spec-links — do not edit -->
- **Code**: `Session#close` · `SessionService#close`
- **Tests**: `SessionCloseIsOwnerOnlyTest`
<!-- /generated -->

#### CV-I10 · A user's "delete conversation" hides it and erases nothing
- **When**: a user deletes a conversation from their history list
- **Rule**:
  - hide the session. Its row, messages (CV-I5) and trace stay.
  - the effect is only on that user's surfaces: it leaves the list, a direct URL answers as if it did not exist, and no
    new turn can attach to that sessionId (it does not revive). The operator surface's history reading is unaffected.
  - **the fact of hiding is readable on the operator surface**: the session row keeps who and when apart from the state
    value, and the operator surface reads both and can find deleted conversations on their own. The deletion time is not shared with the
    session's end time.
- **Why**: physical deletion breaks append-only and operational audit and cannot be undone. Hiding is one state, so a
  later retention policy can sit on top of it. A state value alone does not make an audit: today only the owner can
  delete, so the actor is presumed the owner, but that presumption turns silently false once admin or API-key deletion
  exists; the actor must be recorded before the state. Sharing the end time would record no deletion time for an already
  closed session; kept apart, the pair also shows whether it was closed before deletion.

<!-- generated: spec-links — do not edit -->
- **Code**: `Session#markDeleted` · `SessionService#deleteForUser` · `SessionService#getOrCreate` · `SessionService#getOwnedSession`
- **Tests**: `RefusedTurnLeavesNoUtteranceTest` · `SessionUserDeletionTest`
<!-- /generated -->

#### CV-I10b · A session opened through MCP is not in the person's conversation list
- **When**: an MCP client opens a session
- **If all**:
  - the session's owner is the MCP client (an outside orchestrator)
- **Then**: unlist it from that person's chat history list; its ownership, trace and operator screens stay as they are
- **Otherwise**: MCP continues an existing session; leave its listing unchanged
- **Why**: the list is the conversations a person had in chat. A conversation an outside orchestrator holds is not one
  the person had there, and in the list it would read words the person never said as theirs (ADR m8qx2c).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService` · `SessionService#findForSidebar` · `SessionService#getOrCreate`
- **Tests**: `McpSessionsStayOffTheChatListTest`
<!-- /generated -->

#### CV-I11 · A question edit is "retract, then ask anew", cutting both stores at the same point
- **When**: a user edits an earlier question
- **Rule**:
  - retract (a) the messages from that utterance on **and** (b) the turns started at or after that utterance's time;
    (c) the edited sentence opens a new turn by **the same path** as any utterance.
  - retraction is like CV-I5 and CV-I10: **hiding, not erasure**. Rows, bodies, execution history and nodes stay. The
    effect is in two places only: the next turn's prompt context (CV-I6 skips it) and that person's conversation screen.
    **Operator reading is unaffected, and the fact of retraction is readable on the operator surface** (as CV-I10).
  - retracted turns are not in the preceding context of utterance rewriting either.
  - **any user utterance can be the base.** One that joined a turn (the answer to an ask-back) is recorded
    after its turn started, so the time window does not take that turn; the turn is retracted as well, but it stays in the
    next turn's context as its question alone, since its ask-backs and answer are what the screen cut.
  - there is **no separate "edit" write channel**.
- **See**: CV-C5 (the retraction call)
- **Why**: the conversation lives in two stores, screen messages and the execution history context is rebuilt from
  (CV-I6, CV-I8). Cutting one leaves the LLM remembering a conversation gone from the screen, or the reverse, and both
  look to the user like "I deleted it and it is still there". An edit channel would make two places that start an
  execution, each re-implementing the cancel, attachment and resume branches. No physical deletion, for CV-I10's reason.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatRetractionService#retractFrom` · `TurnRetractionService#retractFrom`
- **Tests**: none
<!-- /generated -->

#### CV-I13 · A turn whose execution is gone does not stay ACTIVE
- **When**: an instance starts, and every sweep interval after that (5 minutes by default)
- **Applies to**: ACTIVE workflows of the entries this sweep runs (Eval, the agent's test run)
- **Evaluation**: first matching row, top to bottom

| # | Condition | fail |
|---|---|---|
| 1 | this instance runs it | no |
| 2 | the instance is starting **and** the operator set its instance id (DEP-D15) **and** the workflow's owner is this instance **and** it started before this process | yes, at once |
| 3 | another process that is still live owns it | no |
| 4 | its last node state save (its start when there is none) is older than the lifetime (600s) | yes, as CV-A6 does |
| 5 | otherwise | no |

- **Also**: the cleanup does not wait for someone to open the session (CV-A6's trigger). A workflow records the
  instance that runs it as its owner; resuming a WAITING workflow moves the owner to the resuming instance in the same
  conditional update as the transition. Without row 2 (no operator-set id, an unrecorded owner, another instance's
  workflow) a turn that died just now stays ACTIVE until the lifetime passes. A turn another live process owns is left
  to that process however old its last save, since a running turn can outlast the lifetime (row 3). Turns of other entries (the console conversation's own turn, report, …) are not swept.
- **See**: CV-A6 · CV-C7
- **Why**: a restart left the turns it cut ACTIVE for good, shown as still running in Trace; most are never reopened,
  so cleanup on the next visit alone never comes. Only one process carries an operator-set id at a time, so whatever
  it owned from before its start was run by the process that just died; a fallback id (host name, a new id per boot)
  can be shared by a live process or changed by a restart, so it cannot skip the time check. Other entries are run elsewhere, so this sweep's "running
  here" record does not know them, and sweeping them would fail a live long turn.

<!-- generated: spec-links — do not edit -->
- **Code**: `OrphanedRunSweeper#sweep` · `OrphanedRunSweeper#sweepAfterBoot` · `OrphanedRunSweeper#sweepPeriodically` · `WorkflowService#claimWaitingForResume` · `WorkflowService#initializeWorkflow`
- **Tests**: `OrphanedRunSweeperTest` · `PreviousProcessLeftoverSweepTest`
<!-- /generated -->

#### CV-I14 · A session takes turns only in the Universe it opened in
- **When**: a new utterance arrives for a session that already exists
- **Evaluation**: first matching row, top to bottom

| # | Condition | continue |
|---|---|---|
| 1 | the session carries no Universe (opened before the stamp existed) | yes |
| 2 | the session's Universe is the Universe the asker stands in now | yes |
| 3 | otherwise | no: refused, and the person asks anew in a new conversation |

- **Also**: the refusal comes before the new turn exists, so nothing of it is recorded in the session. The session
  itself, its messages and its trace stay as they are and stay readable (CV-I10's hiding is a different act).
- **See**: TR-I9 (an utterance's Universe) · UNI-I1 (who assigns a Universe)
- **Why**: a new turn carries the session's earlier turns into its prompt as context, and that prompt is recorded in
  Trace. A turn answered in another Universe would carry that Universe's questions, answers, SQL and sample rows into
  this Universe, where its operators open the turn, and TR-I9 keeps exactly those from them. The prompt would also name
  Semantic Layer objects this Universe does not have. Cutting the context instead would break the thread the person
  thinks they are continuing, so the thread ends at the reassignment.

<!-- generated: spec-links — do not edit -->
- **Code**: `SessionService#getOrCreate`
- **Tests**: `RefusedTurnLeavesNoUtteranceTest` · `SessionTakesTurnsOnlyInItsUniverseTest`
<!-- /generated -->

#### CV-I15 · A turn records where its utterance came from
- **Applies to**: every turn a user's utterance opens, on every channel that opens turns (`web`, `api`, `mcp`)
- **Rule**: the turn keeps the Origin of the request that opened it — Client IP and channel (AU-C7), fixed when the
  turn is created and never changed after. A follow-up turn in the same session keeps its own, so a session spanning
  several access points shows each one. A turn opened with no request (the scheduler) keeps
  none. A turn written before this rule keeps none.
  - The Origin is not copied into the Audit Log: the conversation is the holder of what was asked, and so of where it
    was asked from (AU-I9). Whoever may open the turn (TR-I22) sees it with the turn; no one else does.
  - It does not depend on a Universe using Inquiry Purpose; Inquiry Purpose's own record line keeps its client IP
    beside the choice (IP-C2), which says where the purpose was chosen.
- **Why**: "which access point did this question come from" is asked when a question is under review, and the answer
  has to be there for every Universe, not only those that ask for a purpose. A second copy in the Audit Log would leave
  two authorities that can disagree.

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceReadService#workflowTrace` · `Workflow` · `WorkflowService#newWorkflow`
- **Tests**: `TurnKeepsTheOriginOfItsRequestTest`
<!-- /generated -->

## 4. Contracts

#### CV-C1 · Creating a session
- **When**: a conversation is first addressed by `sessionId`; the client sends `sessionId` on the first call
- **Evaluation**: first matching row, top to bottom

| # | Condition | create | continue |
|---|---|---|---|
| 1 | a session with that ID exists for another user | no; reject (never silently overwrite) | no |
| 2 | a session with that ID exists | no | yes |
| 3 | otherwise | yes | — |

- **Also**: the client chooses how `sessionId` is minted (e.g. UUID).
- **See**: CV-I10 (a deleted session takes no new turn)
- **Why**: one session is one user's thread; a clash that breaks that must show as an error, not as one user writing
  into another's thread.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatMessageController#save` · `ChatMessageService#save` · `SessionService#getOrCreate`
- **Tests**: `ChatMessageReadOwnerTest` · `ChatMessageWriteOwnerTest` · `SessionCreateNeverTakesOverAnotherUsersRowTest`
<!-- /generated -->

#### CV-C4 · Persisting messages
- **Applies to**: messages of a conversation turn; core is responsible, and the web entry layer persists none
- **Rule**:
  - **user utterance**: recorded when the turn's execution starts. It stays even if the execution fails (audit
    consistency).
  - **assistant utterance**: recorded when the turn settles the response going to the user.
  - **waiting branch**: the assistant utterance is the ask-back sentence. The user's answer is recorded as a new user
    utterance and the follow-up response as a new assistant utterance.
  - **turning records into screen representation is the web entry layer's job** (assembly and presentation).
    The stored form is the shape shown, without table rows (CV-I8).
- **Why**: recording the utterance before execution keeps it even when the turn fails; recording the answer only once
  settled keeps partial responses out (CV-A8).

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatMessageController#save`
- **Tests**: none
<!-- /generated -->

#### CV-C5 · Retraction
- **When**: `POST /chat/messages/{messageId}/delete` arrives, "retract this utterance and everything after it"; the
  edited sentence never rides on this call (CV-I11)
- **Evaluation**: first matching row, top to bottom; ownership is judged as at session entry

| # | Condition | retract |
|---|---|---|
| 1 | the conversation is another person's | no; reject with 403 |
| 2 | the conversation is already deleted | no; reject with 404 |
| 3 | the base message is not a user utterance | no; reject with 400 |
| 4 | otherwise | yes |

- **Also**:
  - the base is a user utterance because an answer is recorded after its turn started: an answer as base would leave its
    turn outside the turn window, so the screen loses the answer while the next prompt context keeps it.
  - the message window is cut by **position** in the conversation, not by time, so that two utterances left at the same
    instant have a fixed order and retracting from the same point twice gives the same range.
  - the turn window is **turns started at or after the base utterance's time**, inclusive. The user utterance that opens
    a turn is recorded before its turn's execution (CV-C4), so the base utterance's own turn is inside.
  - an utterance that joined a turn instead (the answer to an ask-back) belongs to the latest turn
    not retracted that started before it. That turn is retracted with its question kept (CV-I11). Retracting from the
    same point again retracts nothing new.
  - an utterance that opened no turn belongs to none, and every earlier turn stays whole: a question just sent, or one
    refused before its turn existed (a Guardrail Block, for one) and recorded with its failure answer. When no turn
    started after the utterance, it joined the latest turn only if that turn had not yet ended when it was sent, or if it
    directly follows another user utterance — an ask-back answer is recorded only once its turn has ended, right after its
    question, while a question after an answer opens its own turn.
  - **idempotent**: what is already retracted is not marked again; the first retraction time stays.
  - a running turn can be retracted too; the new utterance that follows cancel-and-replaces it (CV-I7).
  - pinned outputs (reports, Saved SQL) **do not go down with it**; retraction acts only on the conversation's
    surfaces (CV-I10's scope).
- **Why**: one channel keeps one place that starts executions (CV-I11); cutting by position makes the range repeatable.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatRetractionService#retractFrom` · `TurnRetractionService#retractFrom`
- **Tests**: none
<!-- /generated -->

#### CV-C7 · Workflow status transitions
- **Applies to**: every workflow
- **Rule**:

| From | Event | To |
|---|---|---|
| — | issued (a workflow that starts at once) | ACTIVE |
| ACTIVE | asks back (at most one per session, CV-I7) | WAITING |
| WAITING | resumed | ACTIVE |
| ACTIVE | ends normally | COMPLETED |
| ACTIVE | ends in error | ERROR |
| ACTIVE | stopped (a stop request or a disconnect) | CANCELED |
| WAITING | stopped (a stop request; closing the connection is not a stop) | CANCELED |
| ACTIVE or WAITING | cancel-and-replace | CANCELED, and the new workflow ACTIVE |
| WAITING | a new question that does not name it | CANCELED |
| WAITING, of an Eval Run (Eval, the agent's test run) | the waiting lifetime passes (CV-I13's sweep) | CANCELED |
| ACTIVE | orphan cleanup (CV-A6) | ERROR |

  - the waiting-turn withdrawal, the stop of a waiting turn, orphan cleanup and resume are conditional updates,
    so success goes to exactly one execution (of a concurrent stop and resume of a waiting turn, one wins).
  - the stop of a running turn is not a conditional update: the turn's end is taken once, by the stop or by the turn's
    own end, whichever comes first, and a turn that already ended or asked back is not overwritten by the stop.
  - each transition is atomic; a workflow is never in two states at once.
  - an Eval Run's waiting turn stays WAITING after its run is finalized: an answer within the lifetime still corrects
    that result (TI-I60). Other waiting turns are not swept; the next utterance withdraws them.
- **Why**: concurrent cancels, resumes and cleanups race on the same row; a conditional transition lets exactly one win.
  Nobody comes back to an Eval Run's turn once its answer can no longer come, so without the sweep Trace shows it
  waiting for good while the run already counts it as Fail.

<!-- generated: spec-links — do not edit -->
- **Code**: `OrphanedRunSweeper#sweep` · `WorkflowService#claimWaitingForResume` · `WorkflowService#retireOrphan` · `WorkflowService#retireWaiting`
- **Tests**: `OrphanedRunSweeperTest` · `TurnEndIsTakenOnlyFromActiveTest`
<!-- /generated -->

#### CV-C10 · A workflow is created once per workflowId
- **Applies to**: creating a workflow under a `workflowId` the caller supplied
- **Evaluation**: first matching row, top to bottom

| # | Condition | create |
|---|---|---|
| 1 | a workflow with that ID exists | no; reject |
| 2 | otherwise | yes |

- **Also**: the existing row's terminal state, end time and question stay as they were.
- **Why**: reuse is silently destructive. Result rows are keyed by workflowId, so a second run replaces the first;
  nodes append, so two executions mix under one workflowId as if one turn; and the old turn's terminal
  state (COMPLETED/ERROR) and end time are erased.

<!-- generated: spec-links — do not edit -->
- **Code**: `WorkflowService#createWorkflow`
- **Tests**: `DirectTurnNeverTakesOverAnExistingRowTest`
<!-- /generated -->

## 5. Intended asymmetries

#### CV-A6 · An orphan turn is only cleaned up
- **When**: a session's previous turn is ACTIVE
- **If all**:
  - no process that is still live, other than the one judging, owns it
  - its last node state save is older than the lifetime (600s)
- **Then**: fail it with a conditional update (ACTIVE → ERROR); it does not continue
- **Otherwise**: treat it as a live execution
- **Why**: a dead execution must not hold the session, and continuing it would have the server guess whether the next utterance is a retry.

<!-- generated: spec-links — do not edit -->
- **Code**: `WorkflowService#retireOrphan`
- **Tests**: none
<!-- /generated -->

#### CV-A8 · Cancel-and-replace records no user-visible assistant message
- **When**: cancel-and-replace (CV-I7) ends a turn
- **Rule**: the canceled turn's *assistant* utterance is not recorded: no response was made or it was partial, and the
  record happens only once a response is settled (CV-C4). The canceled user utterance may already be recorded, because
  it is recorded at turn start; consistent with append-only (CV-I5) it stays. Whether the UI shows "canceled
  response" is the transport area's decision.
- **Why**: persisting partial responses as messages adds noise to history understanding. The user's utterance stays;
  only the system response is canceled.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **HTTP auth (JSESSIONID, login, logout)**: `auth_and_roles.md` / `web_integration.md`. This domain's session is a
  *data* identifier; HTTP auth is a *transport* identifier.
- **WebSocket transport / streaming chunk serialization**: web_quvi chat part BFF. This domain covers only which
  messages *are persisted*, not how they reach the client.
- **Frontend display state (drafted message, UI panel, theme)**: web_quvi's chat part or browser localStorage. Session
  and message cover only the *server-persisted thread*.
- **Message full-text search / index**: no retrieval model or search index here; a separate spec if needed. The history
  list's search (`search` on `GET /sessions`) is not this: it matches only the first question of one's own
  conversations, case-insensitive partial match, no index, reading the next page with the same cursor.
- **A conversation branch tree**: a branch per edit point. Large web agents treat edits as branches, not deletion;
  this domain does not. History rebuild (CV-I6) stands on linear execution history; a tree would
  add a parent pointer and active-path choice to turns, and rebuild, stopped-turn context replay and operator reading
  would all have to know the tree. What the person sees is the same as CV-I11 (everything after the edit point goes);
  the only difference is whether one can go back, decided separately if it becomes a real need.
- **Multi-user shared sessions**: one session, one user. Extended when collaborative chat arrives.
- **Conversation export, archive, physical deletion requests (GDPR, …)**: operations policy / data lifecycle. User-led
  hiding (CV-I10) is here; actually deleting stored rows is not.
- **Chat entry's auxiliary domains (feedback, suggested utterances, user preference, …)**: this spec covers thread, turn
  and message only. The first questions an empty screen offers are `starter_question.md`; the rest are other domains even
  if core owns them. The execution history's internal structure is `trace.md`; prompts are the admin area's.

## Appendix

### Open questions

- **Session retention**: automatic expiry and archive of active and inactive sessions are undecided; settled with
  operations. Today the terminal states are closed (CV-I9) and deleted (CV-I10); whether more (archived, expired) are
  needed is decided together.
