# VOC — Business Intent

> ID prefix: VOC
> Related: ADR [gaapxh](../adr/gaapxh-an-mcp-client-leaves-a-voc-through-a-form-the-person-confirms.md) (leaving a VOC from an MCP
>   client), ADR [sdzyiv](../adr/sdzyiv-a-voc-is-an-issue-of-kind-voc.md) (a VOC is an Issue of kind VOC; supersedes
>   [0129](../adr/0129-voc-scope-master-sees-every-universe.md) and [0148](../adr/0148-voc-is-a-conversation-without-closing.md)),
>   [b56rs3](../adr/b56rs3-an-answer-is-never-rated-a-voc-is-the-only-judgement-left-on-it.md) (no rating),
>   [rmka1m](../adr/rmka1m-a-voc-issue-closes-without-an-answer-too.md) (closing without an answer), `issue.md` (the
>   VOC Issue), `universe.md`, `auth_and_roles.md` (roles), `egress_transport.md` (egress),
>   `notification.md` (where a VOC Issue opening is notified)

## 1. Purpose / Why

A user feeling an answer is wrong is the **earliest point** the product can learn of its error; missed, the
error repeats unnoticed, since a wrong answer looks like a successful run. VOC turns it into **work people do**: the
user sends their objection to the answer, with text if they have any to write, and the VOC opens as an Issue of kind VOC in that Universe,
on the list operators already work. An operator answers the reporter there, and they keep talking in one VOC, since
only the reporter knows what should have come out and whether the answer sufficed. The VOC Issue stays open until an
operator closes it, and inside open the last speaker holds the turn: an answer hands it to the reporter, a reply hands
it back. A turn the list cannot show stops the list being the work list. This spec fixes what a VOC holds, what
reaches the reporter, and when its VOC Issue opens and closes; scope, timeline and links of the Issue are `issue.md`.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| operator's turn | Its VOC Issue is open, and nobody answered yet, **or** the reporter replied after the last answer, **or** an operator reopened it by hand after the last answer (VOC-I16). |
| reporter's turn | Its VOC Issue is open, and an operator answered after the reporter's last line **and** after its last reopening by hand (VOC-I16). |
| closed | Its VOC Issue is closed, Completed or Not planned, by an operator, answered last or not (VOC-C10). Not final: a reply makes it operator's turn again. |
| new answer | An answer the reporter has not seen yet. |

### Actions

| Action | Meaning |
|---|---|
| register | Store a new VOC (free-text content, which may be empty) and open its VOC Issue. |
| answer | An operator answers the reporter on the VOC Issue; any number of times; closes it only with close chosen (VOC-C2). |
| close | An operator closes the VOC Issue, Completed or Not planned, by hand or together with an answer (VOC-C10). |
| reply | The reporter adds a message to their own VOC; reopens its VOC Issue if closed. |
| read | Show a VOC or a list of them. |
| withdraw | The reporter deletes their own VOC with its VOC Issue. |
| notify | Tell a Notification recipient that a VOC Issue opened (ISS-I13). |
| reject | Refuse the call; nothing is stored. |
| ask the person | Put a form to the user through their MCP client and act only on what they accept (MSF-C8). |

### Other terms

- **VOC**: an objection a user left on an answer they received. **Reporter**: the user who registered it.
- **VOC Issue**: the Issue of kind VOC a VOC opens (`issue.md`); where operators read, discuss and answer it.
- **operator**: who reads and answers VOCs; a person holding an Issue-handling role (`issue.md`): Universe Admin,
  System Admin, or a Semantic Layer level. An Auditor reads VOC Issues and does not answer them (ISS-A5).
- **Conversation**: one VOC's answers and replies, with their real written times, on its VOC Issue's timeline.
- **Universe**: the data boundary a VOC belongs to (`universe.md`). **Reason**: picked from a fixed list.

## 3. Invariants

#### VOC-I15 · An operator handles a VOC as an Issue of kind VOC
- **Applies to**: every VOC, on the operator's side
- **Rule**: a registered VOC opens one VOC Issue in its Universe, and operators read, discuss, link and answer it
  there, under the Issue's scope, timeline and links. There is no other operator surface for VOCs: the open VOC
  Issues in operator's turn are the queue, ordered like any Issue list so that a VOC with a new reply comes up
  again, operators are told that some wait, and the assignee's own list includes them (ISS-C8).
- **Why**: operators already work the Issue list; a second list for objections is a second place to look, with its
  own order, count and filters to keep in step, and the agent would need tools of its own to read it. Nothing a VOC needs
  is missing from an Issue but what the reporter may see (VOC-I17) and what ends the operator's turn (VOC-I16).

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#create` · `IssueKind` · `IssueService#openVoc`
- **Tests**: `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-I16 · Inside open the last speaker holds the turn; only an operator closes a VOC Issue
- **Applies to**: the state of every VOC Issue
- **Rule**: an answer to the reporter makes an open VOC Issue reporter's turn, and a reporter's reply makes it
  operator's turn; neither closes it. An operator closes it (VOC-C10), and a reporter's reply reopens a closed one
  (VOC-C3). Merging a linked Branch leaves it open (ISS-I6). An operator may reopen it by hand, which makes it
  operator's turn until the next answer, and may answer a closed one, which stays closed.
- **Why**: a question to the reporter ends the operator's turn but not the work; closing on every answer recorded an
  unfinished VOC as done and took it off the open list while the operator waited. The turn follows who spoke last, so
  nobody chooses it on sending: an operator cannot know on sending that it is the last word. Closing is therefore its
  own act, and a reply must bring a closed one back. A merged fix tells the reporter nothing. Reopening by hand only
  adds work, never hides it: a closed VOC may have been last answered, and in reporter's turn the reopened one would
  stay off the operator's queue, the waiting signal and the assignee's list.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueService#answerVoc` · `IssueService#close` · `IssueService#closeMergedInCurrentTransaction` · `IssueService#replyVoc`
- **Tests**: `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-I17 · Only the answer reaches the reporter; comments stay among operators
- **Applies to**: what the reporter sees of a VOC Issue
- **Rule**: the reporter sees the operators' answers and their own replies, in order with their times; whoever
  answered appears only as "operator" (VOC-C9). Comments, links, assignment and every other timeline line stay among
  operators, the agent's comments included.
- **Why**: operators need to discuss a VOC (what is wrong, who fixes it, which Work Issue it led to) without that
  reaching a customer account; what the reporter is told is what an operator chose to send as the answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#threadOf` · `IssueService#vocConversations`
- **Tests**: `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-I3 · A VOC stays in the Universe it was registered in
- **Applies to**: a VOC whose reporter is moved to another Universe
- **Rule**: the VOC and its VOC Issue do not follow the reporter.
- **Why**: it is an event about that Universe's data, answerable by the operators who know it; following would drop
  it from that Universe's Issue list at the move.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVoc` · `ChatVocService#create`
- **Tests**: none
<!-- /generated -->

#### VOC-I6 · The reporter can withdraw their own VOC
- **Applies to**: a registered VOC
- **Rule**: its reporter can withdraw it (VOC-C8).
- **Why**: only the reporter knows of a misfire or wrong entry; if they cannot act after submission, it stays open on
  the operators' list.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocReporterController#withdraw` · `ChatVocService#withdraw` · `IssueService#deleteVoc`
- **Tests**: `ChatVocWithdrawOwnershipTest`
<!-- /generated -->

#### VOC-I7 · Ownership, not role, divides who does what
- **Applies to**: every action on a VOC
- **Rule**: the reporter reads, replies to and withdraws the VOCs they registered. An operator reads and answers
  VOCs on their VOC Issues, in the Issue scope (ISS-I1); no operator deletes a VOC.
- **Why**: a VOC belongs to who left it; an owner who cannot reach it cannot undo a misfire (VOC-I6). An operator's
  delete would make a VOC vanish without the reporter being told anything.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#requireReporter` · `IssueService#HANDLERS`
- **Tests**: `ChatVocWithdrawOwnershipTest`
<!-- /generated -->

#### VOC-I8 · VOC content never goes out in a notification
- **Applies to**: every notification about a VOC
- **Rule**: the content is not sent, and neither is the VOC Issue's title, which is the start of the content. The
  reason goes in their place: it is read from the first line of the stored content, and content without a reason line
  sends none.
- **Why**: the content holds the user's question, the agent's answer and the executed query whole; sending it out
  exports the customer's business data. The reason comes from a fixed list, holds no business data, and is the
  receiver's minimum clue to classify and route.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueOpenedNotifier#contentOf` · `VocReason#of`
- **Tests**: `IssueOpenedNotificationTest` · `VocReasonTest`
<!-- /generated -->

#### VOC-I9 · Reporter and operator surfaces are different places
- **Applies to**: every VOC surface
- **Rule**: the reporter sees only their own VOCs, on the user screen; the operator's surface, the Issue screen, is
  never opened to them by role.
- **Why**: per-role exceptions on one surface make every later lookup inherit the lowest threshold.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocReporterController` · `ChatVocService#myVocs` · `SecurityConfig`
- **Tests**: none
<!-- /generated -->

#### VOC-I11 · The reporter can reply at any time
- **Applies to**: the reporter's own VOC, before **or** after an answer
- **Rule**: the reporter can reply, and the VOC becomes operator's turn: its VOC Issue reopens if closed (VOC-C3).
- **Why**: else a short answer leaves the reporter only a new, unlinked VOC on the same matter; a deployment inside
  the customer has no support channel outside the product.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVoc#markReplied` · `ChatVocService#reply` · `IssueService#replyVoc`
- **Tests**: `AVocCloseRacingAReplyLeavesNoReplyUnansweredTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-I12 · A new answer shows before the reporter opens their VOC
- **Applies to**: the reporter's screen
- **Rule**: that a new answer is waiting is visible **before** the reporter opens the VOC (VOC-C6).
- **Why**: answers arrive when the reporter has no reason to look; shown only when sought, they go unknown.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVoc#markAnswered` · `ChatVocService#countMyAwaiting`
- **Tests**: `ChatVocNewArrivalsSurfaceTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-I13 · A VOC and its utterance point to each other
- **Applies to**: a VOC and the utterance it is about
- **Rule**: links run both ways: the VOC Issue links the Trace turn, and that turn leads to the VOC Issue,
  shown to the Issue-handling roles in the Issue scope (ISS-I1). Where VOC is unused the place is empty, and the
  screen need not tell empty from "not looked at yet": the domain is absent there.
- **Why**: discovery (utterance history) and handling (the Issue list) treat one event; one-way, it sits on two lists
  matched by eye and is investigated twice, and matching lists, the only way to ask "did this failure draw a VOC?",
  is dropped first as volume grows.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#filterWorkflowIdsWithVoc`
- **Tests**: none
<!-- /generated -->

#### VOC-I14 · An answer is never rated; a VOC is the only judgement a user leaves on it
- **Applies to**: every surface that shows an answer, in every deployment
- **Rule**: no surface asks the user to rate an answer (thumbs up or down, stars, a scale, "was this helpful"),
  whatever the count would be used for, and no setting opens one. A user who objects to an answer raises a VOC.
- **Why**: a deployment is its own sample for good — a few hundred questions a day, rated by a self-selected few,
  often under an account a team shares — and a count labelled satisfaction makes that noise look like a measure.
  Consumer products average a weak signal over millions of pooled users; a deployment cannot pool, and its
  denominator does not grow with time. The user asked because they did not know, so a rating scores plausibility,
  not correctness. Noticing a number is wrong is cheaper than confirming it is right, so the objection, with its
  content, is the judgement worth keeping.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### VOC-I18 · VOCs raised before this move to Issues with their conversation and times
- **Applies to**: a VOC registered before VOCs opened Issues
- **Rule**: at startup it is moved to a VOC Issue with its Conversation and their original times; one answered
  (the operator spoke last) becomes a closed VOC Issue, any other an open one. The move is idempotent and one VOC at
  a time: a VOC that fails stays as it was and is tried again at the next startup, and the rest still move. The old
  Conversation storage is left in place and no longer read.
- **Why**: operators see VOCs only on the Issue list, so a VOC not moved would be invisible to them. The original
  times keep the list's order and the reporter's view as they were; a VOC moved twice would stand twice in the queue.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#migrate` · `VocIssueMigration`
- **Tests**: `VocIssueMigrationTest`
<!-- /generated -->

## 4. Contracts

#### VOC-C1 · Register
- **When**: a user submits the registration Universe, the run, the utterance context and the content, which may be empty
- **If all**:
  - a Universe is present
  - the utterance it names, when one exists, is a turn the reporter can see (TR-I22)
- **Then**: register: the VOC is stored and its VOC Issue opened in that Universe, with no assignee or due date, the
  reporter as its creator, the content as its body, the utterance (question, answer, SQL) on it and a link
  to the Trace turn. Success means both, whether or not a notification went out (ISS-I13).
- **Otherwise**: reject (VOC-I3 cannot hold, or the reporter would point at a turn they cannot see)
- **Also**: the content is free text with no reason list, here and on an MCP client (VOC-C12), so that sending one is a
  single press and a person who wants to say more says it in full. The Issue title is the first line of the content; with
  none, it is the question the VOC objects to, so the Issue list does not fill with bare "VOC" lines. Only a Notification's
  report (VOC-A5) still carries a reason, and a VOC registered before this keeps the one it has.
- **Why**: the VOC is the record; the notification is extra. Stored and opened together, no VOC exists that
  operators cannot see.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#create` · `ChatVocService#requireVisibleTurn` · `ChatVocService#titleOf` · `IssueService#openVoc`
- **Tests**: `ChatVocReportsOnlyVisibleTurnTest` · `ChatVocWithoutTextTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-C2 · Answer
- **When**: an operator answers the reporter on a VOC Issue
- **If all**:
  - the body is not empty
- **Then**: answer: it is a new answer until the reporter opens the VOC (VOC-I12), and an open VOC Issue becomes
  reporter's turn and stays open; with close chosen, Completed or Not planned, it then closes (VOC-C10). A closed one
  takes the answer and stays closed
- **Otherwise**: reject
- **Also**: the operator tool `EditIssues` op `answerReporter` raises the answer as a card showing the text the reporter will
  read; it is sent only when an operator presses it, on this same path, and in a turn no person is present for no card
  is raised (ISS-A2).
- **Why**: an empty answer would read "answered" to the reporter while telling them nothing. An answer that ends the
  turn but not the work keeps a question to the reporter from reading as done; closing with it stays one step because
  the last answer is usually the end.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVoc#markAnswered` · `ChatVocService#onVocAnswered` · `IssueService#answerVoc`
- **Tests**: `IssueCardToolsWriteOnlyOnAPressTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-C3 · Reply
- **When**: someone replies to a VOC
- **If all**:
  - the caller is its reporter
  - the reply is not empty
- **Then**: reply; the VOC becomes operator's turn, answered before **or** not: a closed VOC Issue reopens, an open
  one stays open (VOC-I11)
- **Otherwise**: reject
- **Why**: the channel is open only on one's own VOC (VOC-A4).

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVoc#markReplied` · `ChatVocService#reply` · `IssueService#replyVoc`
- **Tests**: `AVocCloseRacingAReplyLeavesNoReplyUnansweredTest` · `ChatVocTurnFollowsLastSpeakerTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-C10 · Close
- **When**: an operator closes a VOC Issue, Completed or Not planned
- **Evaluation**: first matching row, top to bottom

| # | Condition | close |
|---|---|---|
| 1 | an answer comes with it | as VOC-C2: an open one closes after the answer; a closed one stays closed |
| 2 | the VOC Issue is closed | no (reject) |
| 3 | otherwise | yes, with the reason, in either turn; a remark is a comment among operators (VOC-I17) |

- **Why**: a VOC is an Issue, and closing one is handling it. A VOC with nothing to tell its reporter (spam, a
  duplicate, a test report) would otherwise close only by sending a formal answer, which reaches the reporter, cannot
  be edited and reads "answered". The reporter is not left waiting: their status reads closed without answer
  (VOC-C11), and one reply brings it back to operator's turn (VOC-C3).

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueService#answerVoc` · `IssueService#close`
- **Tests**: `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-C11 · The reporter's status of a VOC
- **Applies to**: each of the reporter's own VOCs, as their screen reads it
- **Evaluation**: first matching row, top to bottom

| # | Condition | read |
|---|---|---|
| 1 | it has a new answer **and** the reporter has not opened it since | new answer |
| 2 | it is closed **and** an operator answered after the reporter's last reply | completed |
| 3 | it is closed | closed without answer |
| 4 | an operator answered after the reporter's last reply | answered |
| 5 | otherwise | awaiting answer |

- **Why**: once closing is an operator's own act, it is the one thing that tells the reporter no reply is expected;
  without it a question waiting on them and a finished VOC look the same. A VOC closed with the reporter's last words
  unanswered reads apart from a completed one: "completed" would claim an answer they never got, and "awaiting answer"
  a reply that is not coming. A new answer comes first because it is what
  they have not read (VOC-I12). A reopening by hand is not a Conversation line (VOC-I17), so it leaves the reporter's
  status where it was.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#myVoc` · `ChatVocService#myVocs` · `IssueService#closedIds`
- **Tests**: `ChatVocTurnFollowsLastSpeakerTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-C6 · New answer count
- **Applies to**: the reporter's screen
- **Rule**: the number of the reporter's own VOCs with a new answer, visible before the VOC list
  is opened.
- **Why**: see VOC-I12.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocRepository#countAnswerUnread` · `ChatVocRepository#findWithIssueByAnswerUnread` · `ChatVocService#countMyAwaiting` · `IssueService#vocAnsweredLast`
- **Tests**: `ChatVocNewArrivalsSurfaceTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-C8 · Withdraw
- **When**: someone withdraws a VOC
- **Evaluation**: first matching row, top to bottom

| # | Condition | withdraw |
|---|---|---|
| 1 | the caller is not its reporter | no (reject) |
| 2 | an operator has answered it at least once | no (reject) |
| 3 | otherwise | yes, deleting the reporter's replies and the VOC Issue with its timeline, links and body |

- **Why**: withdrawing an answered VOC would mean the reporter deleting what the operator wrote. Deleting the VOC
  Issue with it is the one case an Issue is deleted: left behind, it would stand open for a VOC that no longer
  exists, and comments operators left before answering were about that VOC.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#withdraw` · `IssueService#deleteVoc`
- **Tests**: `ChatVocWithdrawOwnershipTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-C12 · Register from an MCP client
- **When**: a user's MCP client calls `RegisterVoc` on the data surface with the `workflowId` of an answer
- **Evaluation**: first matching row, top to bottom

| # | Condition | ask the person | register |
|---|---|---|---|
| 1 | the `workflowId` is not a finished answer of the caller's own | no: the call fails and nothing is written | no |
| 2 | the client cannot show a form (MSF-C8 row 1) | no: the result says nothing was written | no |
| 3 | otherwise | yes: one form showing the question the answer was about and the text the agent wrote, editable, as a title (its first line) and its details, with no reason list | only on an accepted form whose title and details are not both empty |

- **Also**:
  - The VOC is registered as in VOC-C1, as the token's person: the answer must be a turn they can see, and the VOC opens in
    the Universe they stand in. The question, answer and SQL on the VOC are read from the stored turn, never from what the
    agent sent.
  - The form's answer is judged as in MSF-C8: signed, used once, bound to the call. A form not accepted, or accepted with
    an empty text, registers nothing; the empty text is refused before anything is stored and can be answered again.
  - The VOC has no reason line: the text is the content as the person confirmed it, so its first line is the Issue title
    and a notification carries no reason (VOC-I8). The agent writes the text freely — the problem, what the user said, what
    was expected, what it checked — and the tool's description asks for a one-sentence first line.
  - The tool is offered to a person only where the chat screen's VOC entry (`vocSubmit`) is open to them, and not where chat is off.
  - Each offer (the first call), and each form the person declines or registers, leaves one Audit Log line named after the
    tool with its stage, so that offers can be counted against registrations. That count tunes when the tool is offered; it
    does not measure the quality of answers (§6). A decision made in chat's report form is the screen's, not this tool's.
  - The form shows no answer text: a client draws it as plain text and drops line breaks, so an answer's tables and
    emphasis arrive as symbols in one block. The question says which answer it is; the answer and SQL go on the VOC when it
    is registered. A form field is drawn on one line and the form has no multi-line field, so the text is split into a
    title and details, each read and edited in full, and joined back on registration.
  - When an agent offers it is fixed by situation and not by phrases: when the user's own words about an answer they
    received show doubt, contradiction, surprise or a gap from what they expected, and the answer still looks wrong after
    the agent tried to fix it in the conversation, or the cause looks beyond what it can change (data that is not there, a
    definition that differs). A user who says an answer is wrong wants a right one first. Not when they only explore or ask
    for another presentation, and not on an answer nobody questioned. The agent asks first, once per answer, and does not
    offer again after a decline. Once it is due the agent stops asking the user for more conditions or data over the same
    disagreement and offers instead. That moment stands where an agent reads it before opening the tool — the agent's
    standard prompt and the data surface's instructions — as well as in the description, since a client opens a
    tool's definition only when it decides to use it. No pattern, such as a repeated question, decides it: the agent reads the whole
    conversation, and the person's confirmation filters a wrong offer. Never as a
    rating (VOC-I14). On quring, where an Ask Order reaches the owners of the definition in question, the agent asks them
    first and offers the VOC when nobody can be asked or nobody answers (SG-I25). The server cannot see the moment, so the description is the only control; it is judged by the offer
    counts (above).
- **See**: VOC-C1 · VOC-I14 · MSF-C8
- **Why**: a wrong answer reached through MCP otherwise looks like a successful run and no signal reaches the operators; the
  agent knows the conversation, so it writes the situation in full, and the person confirms and may correct it. A write has one outlet per channel, so the chat screen keeps
  its own entry beside this one (UX-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpPersonDecision#vocAsk` · `McpServer#INSTRUCTIONS_DATA` · `McpVocCatalog` · `McpVocToolService#callTool` · `McpVocToolService#register` · `ToolDeferral`
- **Tests**: `McpRegisterVocDecisionTest` · `RegisterVocOfferTimingIsReadBeforeExpansionTest`
<!-- /generated -->

#### VOC-C9 · Reading my VOCs
- **Applies to**: the reporter's view of their own VOCs
- **Rule**: found by reporter, not Universe: the reporter handles only their own, so Universe isolation has no
  place. Opening one shows its Conversation (VOC-I17), but whoever answered appears only as "operator"; that account
  is never sent to the reporter.
- **Why**: people with no role reach this surface; leaked operator names let them collect operator accounts.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocRepository#findByUserIdOrderByRegisteredAtDesc` · `ChatVocService#myVoc` · `ChatVocService#myVocs`
- **Tests**: `ChatVocMyListCarriesFullTextTest` · `ChatVocReporterSeesNoOperatorAccountTest` · `VocIsAnIssueTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### VOC-A3 · A VOC can be raised outside a chat Session
- **Applies to**: a VOC raised from the Notification response link (VOC-A5)
- **Rule**: it has no Session to point to, so its Session coordinates are empty. A report cannot raise a VOC: the answer a report-screen VOC would be about is not clear.
- **Why**: limiting VOC to chat would leave no way to report a Notification's answer, which was given in the caller's
  turn and not the reporter's Session.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#create`
- **Tests**: none
<!-- /generated -->

#### VOC-A4 · A reply reopens the VOC Issue, with no limit
- **Applies to**: the reporter's replies
- **Rule**: every reply makes the VOC operator's turn again, reopening its VOC Issue if closed; it is not blocked.
- **Why**: a reporter speaking, only on their own VOC, means the operator has something to see; a count limit leaves
  a blocked reporter only an unlinked new VOC.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVoc#markReplied` · `ChatVocService#reply` · `IssueService#replyVoc`
- **Tests**: `VocIsAnIssueTest`
<!-- /generated -->

#### VOC-A5 · A Notification recipient reports an answer that is not theirs, through the mail's link
- **Applies to**: a VOC raised from the response link in a Notification mail whose table comes from an agent
  answer, when the recipient chooses to report it to the operator from the page the link opens
- **Rule**: the reporter is whoever opens the link signed in, and the reported answer is the turn of the person who
  called the Notification. Only that signed link opens this exception: it points at one answer's table, expires seven
  days after the mail went out, and opens only for a person of the Notification's Universe. Opening the link stores
  nothing; the report is stored only when the recipient sends it. The report shows the table as the mail carried it, read
  from the stored answer and masked for the person opening it, never re-run; the further rows it offers,
  which can be picked too, and the download of every row are `notification.md`'s and never show the opener
  rows their own access would not. The VOC has no Session, and its body holds
  the reason, the rows picked and the content. The utterance it is about names the recipient, when the
  mail went out, and who called the Notification. From then on it is a VOC like any other: the reporter reads, replies to and withdraws it (VOC-I7), and the
  answer reaches them only on the user screen (VOC-I12). The same report is also a comment on that Notification's
  QuFeed Issue, which links this VOC (ISS-I14).
- **Why**: a Notification is read by people who did not ask the question, often outside the chat screen, and the one who
  sees a wrong row is the one who received it. Without this path they have no way to object, and the error repeats in
  the next run. The link stands for "this person received that mail" and the sign-in for who they are; the Universe
  check keeps a forwarded mail from opening a report in another Universe. Mail security scanners open links in advance,
  so opening must not count as reporting. Re-running the query would show rows other than the ones received.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatVocService#createForNotification` · `McpNotificationToolService#callTool` · `Nl2sqlResultStorageService#noticedPage` · `NotificationResponseLink` · `NotificationResponseService#report` · `NotificationResponseService#view`
- **Tests**: `ChatVocReportsOnlyVisibleTurnTest` · `NotificationReportIsOneUnitTest` · `NotificationResponseAccessTest` · `NotificationResponseIssueTest` · `NotificationResponseLinkTest`
<!-- /generated -->

## 6. Out of scope

- **Automatic classification or judgment of VOC content**: people read and answer. A VOC moves no state elsewhere
  either — it is a routing signal, not a judgment. The agent may draft an answer for an operator to send; it does not
  answer the reporter.
- **External notification of answers and replies**: the product's own display tells the other side (operator:
  the VOC Issue back in operator's turn on the Issue list; reporter: VOC-I12). This holds for a VOC raised from a Notification mail
  too (VOC-A5): the answer is not mailed back.
- **Counting VOCs as a quality metric**: a VOC is a routing signal, not a measurement.
- **Measuring user satisfaction by asking**: no rating is asked on an answer (VOC-I14); what the product records is
  what users do and what they object to.
- **An operator deleting a VOC**: only its reporter withdraws it (VOC-C8); a VOC that needs no work is answered and
  closed as Not planned.
- **Searching VOCs by content**: the Issue list finds by title (ISS-C3).

## Appendix

### Open questions

- **Reporting by replying to a Notification mail**: quvi-data only sends mail, so a reply needs a mailbox quvi-data reads, a
  way to tie a sender address to an account, and filtering of automatic replies. Left until a deployment asks for it.
- **A response link in Webhook notifications**: only the mail carries one (VOC-A5). A Webhook body template has no
  placeholder for it yet.

- **A VOC waiting long in reporter's turn**: an operator closes it by hand, Not planned, when they judge it stale.
  Whether to remind the operator or close it after a period is left until real waits are seen.

- **Should the reason be a value separate from the content?** Only a Notification's report and VOCs registered before
  VOC-C1 dropped the list carry a reason, one line in the content body; VOCs cannot be searched or counted by it. With
  no list on the other paths, whether to bring one back as a value waits for operators to ask for a way to sort VOCs.
