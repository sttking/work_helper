# Issue — Business Intent

> ID prefix: ISS
> Related: ADR [sdzyiv](../adr/sdzyiv-a-voc-is-an-issue-of-kind-voc.md) (VOC Issue; System Admin's scope),
>   ADR [k6x5b6](../adr/k6x5b6-quvibot-edits-an-issue-by-card-on-the-screens-path.md) (edit card),
>   ADR [n3dqxb](../adr/n3dqxb-assigned-to-me-keeps-an-assigned-voc-in-reporters-turn.md) ("assigned to me" keeps a VOC in reporter's turn),
>   `sl_version.md` (merge), `voc.md` (the VOC Issue's reporter side), `suggestion.md` (same card rule),
>   `mcp_server_forward.md`, `auth_and_roles.md`, `ui_ux.md` (one outlet for a write), `survey.md` (the Product skill that opens Questions),
>   `notification.md` (where an Issue opening is notified),
>   ADR [p1xcde](../adr/p1xcde-sent-notifications-gather-on-one-qufeed-issue-per-recipient-and-trigger.md) (sent Notifications gather on one QuFeed Issue per recipient).

## 1. Purpose / Why

Operators using the operator tools from a general-purpose agent (Claude Code and the like) file problems (a wrong Semantic
Layer definition, a Gold SQL missing a condition, a business request) as GitHub issues with due date and
assignee. **An air-gapped deployment has the LLM but no place for this**: no outside tracker is reachable, and
the body would carry business data (questions, SQL, counts). SL Version has Branch, Pull Request, merge and
revert, fed by VOC and Suggestion; missing is **the unit of work before a Branch**. Issue puts it
inside the data's boundary: the product supplies storage, identity, permission, links and notice; the model
drafts and finds the assignee.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| open | Work to do. |
| closed: Completed | The work was done. |
| closed: Not planned | Decided not to do. |

### Actions

| Action | Meaning |
|---|---|
| raise | The agent shows a draft card or an edit card in the conversation; writes nothing. |
| create | Store a new Issue from the draft card. |
| list | Show the Universe's Issues (ISS-C3); every Universe's for System Admin (ISS-I1). |
| edit | Change title, kind, assignee or due date. |
| apply | Run an edit card's fields as edit, its state as close or reopen, its targets as link and its removals as unlink. |
| comment | Add a comment to the timeline. |
| amend | A comment's author replaces its text. |
| remove | A comment's author takes it off the timeline. |
| link | Point the Issue at a target; unlink removes one. |
| close | Set the Issue closed with a reason. |
| reopen | Set a closed Issue open. |
| record | Append one line to the timeline. |
| open | The agent stores a new Question (`EditIssues` op `create`, kind `QUESTION`); no card, no assignee (ISS-I9). |
| answer | A person picks options of a Question and/or writes a free answer; the Question closes (ISS-I10). |
| answer the reporter | An operator answers a VOC Issue's reporter, who sees only these lines; closes it only with close chosen (VOC-C2). |
| reject | Refuse the call; nothing is written. |
| delete | Remove Issues with timelines, links and bodies. |

### Other terms

- **Issue**: one piece of work in a Universe: who fixes what by when. Title, body, kind, assignee, due date, state.
- **Form**: Work or Question. A Work Issue is what a person files; a Question is a choice a person answers.
- **Question**: an Issue that asks one thing with 2 to 4 options, single or multiple pick, plus the aggregate SQL and
  result that raised it. Answered by picking and/or a free answer; the answer is not an edit (ISS-I11).
- **Kind**: Semantic Layer, Gold SQL, Business request, VOC or QuFeed. A **VOC Issue** (kind VOC) is what a user's VOC
  opens (ISS-I12, `voc.md`); a **QuFeed Issue** (kind QuFeed) is one recipient's Notifications, each delivery
  a comment holding what was sent, with the recipients' responses (ISS-I14). In the form filter both count with Work.
- **Assignee**: the one person holding it; may be empty. **Due date**: a day, not a time; may be empty.
- **Link**: a pointer, not a copy, to a Trace turn, VOC, Suggestion, Eval Case, Branch or Pull Request. A link to a
  Branch **closes**: its merge closes the Issue (ISS-I6). A link to a Pull Request either **closes** the same way or is
  a **ref**, which only points. As on GitHub, a ref is not a mention: it is a link, listed on both sides.
- **Timeline**: comments and events (opened, assigned, due date, kind, title, link, closed, reopened, and on a VOC
  Issue answered the reporter and reporter replied).
- **Draft card**: raised by `EditIssues` op `create`; editable title, kind, assignee, due date, body; it is confirmed to create or discarded.
- **Edit card**: raised by `EditIssues` op `edit` on an existing Issue; for each of title, kind, assignee and due date that would
  change, its value when the card was raised and an editable new value; whether it closes (with the reason) or reopens;
  the targets to link and the links to remove; it is applied or discarded.
- **via the agent**: a timeline line the agent left for the person it talks with; the actor is always that person.
- **Issue-handling role**: in the Issue's Universe, a curator (`auth_and_roles.md`): Universe Admin, System Admin
  or a Semantic Layer level. **Issue-reading role**: those and Auditor (ISS-A5).

## 3. Invariants

#### ISS-I1 · An Issue belongs to its Universe
- **Applies to**: every list, read and write
- **If all**:
  - the Issue's Universe is the caller's, taken from identity only, never from the request, **or** the caller is
    System Admin
- **Then**: list, read or write it
- **Otherwise**: as if absent: not listed, reads and writes rejected as not found.
- **Also**: System Admin reads and handles the Issues of every Universe, of every kind, but creates a Work Issue and
  answers a Question in their own Universe only. The agent's Issue tools stay in the conversation's Universe, whoever
  the person is.
- **Why**: its body and links are that Universe's data; "exists but not permitted" makes Issue numbers a probe.
  System Admin answers for the deployment as a whole, so a problem spanning Universes must be visible in one place;
  standing in each Universe in turn would move their other work across boundaries while they look. A conversation's
  tools read that Universe, so an Issue of another would point at links the conversation cannot follow. An answer
  can have the Semantic Layer edited as the answerer on a Branch (ISS-I11), and a System Admin edits another Universe only by
  standing there (AR-I1); an answer to another Universe's Question would close it with nothing written.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController#requireAny` · `IssueRepository#search` · `IssueService#requireInScope` · `UniverseScope`
- **Tests**: `IssueUniverseIsolationTest` · `ReadIssuesHandlerTest`
<!-- /generated -->

#### ISS-I2 · Issues are outside the Version axis
- **Applies to**: every Issue
- **Rule**: not forked, merged or reverted with a Branch.
- **Why**: it records work on a definition, not a definition; on a Branch it would vanish with the Branch.

<!-- generated: spec-links — do not edit -->
- **Code**: `Issue` · `IssueLink`
- **Tests**: none
<!-- /generated -->

#### ISS-I3 · Only the draft card creates a Work Issue, and the person who confirms it creates
- **Applies to**: creating a Work Issue
- **Rule**: the agent only raises the card; it has no tool that creates one. Whoever confirms the card creates,
  with the fields the card shows then. A Question (ISS-I9), a VOC Issue (ISS-I12) and a QuFeed Issue (ISS-I14) are
  the Issues opened without a card.
- **See**: UX-I1
- **Why**: assigning adds to someone's work, so the model's reading of an operator must not assign. Two outlets
  for one write split checks and defaults.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditIssuesHandler` · `IssueController#create` · `IssueService#create`
- **Tests**: `IssueDraftCardCreatesOnceTest`
<!-- /generated -->

#### ISS-I4 · One draft card creates at most one Issue
- **When**: the person confirms the draft card to create
- **If all**:
  - no Issue was created from this card
- **Then**: create
- **Otherwise**: reject
- **Why**: that the card was confirmed is not in the conversation record; each reopened conversation would add it again.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueService#create` · `IssueService#createdFromDraft` · `UniverseRepository#lockForDraftCardCreate`
- **Tests**: `IssueDraftCardCreatesOnceTest` · `TwoPressesOfOneDraftCardCreateOneIssueTest`
<!-- /generated -->

#### ISS-I5 · The assignee holds an Issue-handling role
- **When**: an assignee is given, at create **or** edit
- **If all**:
  - the person holds an Issue-handling role
- **Then**: create or edit with that assignee
- **Otherwise**: reject
- **Why**: held by someone who cannot open the Issue screen, it is on nobody's list.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueService#HANDLERS` · `IssueService#assignees` · `IssueService#requireAssignee`
- **Tests**: `IssueAssigneeEligibilityTest`
<!-- /generated -->

#### ISS-I6 · Merging a linked Branch closes the Issue
- **When**: a Branch is merged
- **If all**:
  - the Issue is open
  - it has a closing link to that Branch **or** its Pull Request
  - it is not a VOC Issue
- **Then**: close as Completed, closed by whoever merged
- **Otherwise**: leave it. A revert closes nothing.
- **Also**: Branch and Pull Request links take only this Universe's Branches.
- **Why**: the work ends when its definition goes into operation; else merged work stays open. Another Universe's
  merge must not close it. A VOC Issue is closed by an operator (VOC-I16): a merged fix tells the reporter nothing,
  and answering them is a person's act.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueLinkType#closesOnMerge` · `IssueMergeTrigger` · `IssueService#closeMergedInCurrentTransaction` · `IssueService#resolveLink`
- **Tests**: `IssueClosesWhenLinkedBranchMergesTest` · `IssuePullRequestRefDoesNotCloseTest`
<!-- /generated -->

#### ISS-I7 · The timeline records changes; only a comment's author changes a comment
- **Applies to**: every timeline
- **Rule**: each change of assignee, due date, kind, title, link or state records one line, and no such line is
  edited or deleted. A comment is the exception: its author amends or removes it (ISS-C12). Closed Issues take comments.
- **Why**: the Issue, not the Audit Log, answers who assigned and closed it when; later objections continue there. A
  comment is its author's own words and records no change, so a typo or a note left on the wrong Issue is theirs to fix
  without rewriting that history.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController` · `IssueRecorder#record` · `IssueService#comment` · `IssueService#update`
- **Tests**: `CommentIsAmendedAndRemovedOnlyByItsAuthorTest`
<!-- /generated -->

#### ISS-I8 · Bodies and comments never leave the product
- **Applies to**: every signal about an Issue
- **Rule**: an Issue's body, comments and Question are never sent out. Assignment and a waiting VOC show in the
  product: the assignment indicator, "Assigned to me", and — for a person who turned it on in their browser — a browser
  notification that repeats the indicator's kind and count while QUVI is open in their browser. The only signal that leaves is
  ISS-I13's, and it carries the number, kind, Universe, time opened, title (a VOC's reason in place of its title;
  none for a Question) and a link — nothing else.
- **Why**: bodies carry questions, SQL and counts; sending them out exports business data (as VOC-I8). The title is
  what the Issue list already shows anyone who handles Issues; a VOC's title is the start of its content, and a
  Question's title is its question, so neither goes.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController#assignedCount` · `IssueOpenedNotifier#contentOf` · `IssueService#countOpenAssigned`
- **Tests**: `IssueOpenedNotificationTest`
<!-- /generated -->

#### ISS-I9 · A Question opens without a card, and without an assignee or due date
- **Applies to**: opening a Question
- **Rule**: only the agent opens one (`EditIssues` op `create` with kind `QUESTION`, SUR-C3), as the person it works for in that turn, recorded via
  the agent. It needs a question, a header and 2 to 4 options; it never carries an assignee or a due date. A person
  assigns it afterwards, to whoever knows the answer.
- **Why**: a Question adds nobody's work until a person routes it, so ISS-I3's reason (a model's reading must not
  assign) still holds; a card would wait for a confirmation in a turn where no one is
  there to confirm it. Without options a person could not answer by picking.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditIssuesHandler` · `IssueService#openQuestion`
- **Tests**: `QuestionIssueIsAnsweredOnceByPickingTest` · `QuestionStopsAtTheCapAndNeverReasksTest`
<!-- /generated -->

#### ISS-I10 · A Question is answered once, by its own options or a free answer
- **When**: a Question is answered
- **Evaluation**: first matching row, top to bottom

| # | Condition | answer | reject |
|---|---|---|---|
| 1 | it is not a Question, or it is closed or already answered | no | yes |
| 2 | the answerer's Universe is not the Question's (a System Admin reading across Universes, ISS-I1) | no | yes |
| 3 | a picked label is not one of its options | no | yes |
| 4 | it is single pick and more than one label is picked | no | yes |
| 5 | nothing is picked and the free answer is empty | no | yes |
| 6 | a Branch is given that is not an open Branch of this Universe | no | yes |
| 7 | otherwise | yes | no |

- **Also**: the answerer holds an Issue-handling role, i.e. can edit the Semantic Layer. The agent's `EditIssues` op
  `answerQuestion` raises the answer as a card and the person who presses it answers, on this same path; in a turn no
  person is present for it raises none. Answering records one line
  (the labels; the free answer as its body) and closes the Question as Completed. Assigning and closing as Not
  planned with a reason ("the question is wrong") stay the ordinary edits.
- **Why**: a pick outside the options would be an answer nobody was shown. Answering twice would leave two answers to
  one question.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController#answer` · `IssueService#answer`
- **Tests**: `IssueCardToolsWriteOnlyOnAPressTest` · `QuestionAnswerNeedsSemanticLayerEditTest` · `QuestionIssueIsAnsweredOnceByPickingTest` · `TwoAnswersRacingOnOneQuestionLeaveOneAnswerTest`
<!-- /generated -->

#### ISS-I11 · An answer is not an edit; it is recorded, and the edit comes later on a Branch
- **When**: a Question's answer is committed
- **Rule**: the answer is recorded with the Question, with the Branch the answerer chose when one was chosen, and the
  Question closes as Completed. Nothing in the Semantic Layer or context is written by answering. An edit made from the
  answer is another act: it is made on a Branch, never on main.
- **Why**: the person answers what they know, a fact of the organization; turning it into definitions is the editing
  agent's work. On a Branch the change waits for a person's merge (SV-I28), so an answer misread is caught in the
  Branch's diff, not in production.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnswerBranchService#remembered` · `IssueService#recordAnswerRun`
- **Tests**: `ComponentFactoryTest` · `OnlyAnAppliedEditCountsAsWritingToTheBranchTest`
<!-- /generated -->

#### ISS-I12 · A VOC Issue opens only from a VOC and keeps its kind
- **Applies to**: kind VOC
- **Rule**: only registering a VOC opens one (VOC-C1), without a card, an assignee or a due date, its creator the
  reporter. VOC is not a kind on the draft card or in `EditIssues` op `create`, and no edit changes an Issue to or from it. A fix
  found from a VOC is a separate Work Issue that links the VOC.
- **Why**: a VOC Issue's state follows its Conversation (VOC-I16) and only its answers reach the reporter (VOC-I17). A
  Work Issue turned VOC would have no reporter to answer; a VOC turned Work would leave its reporter unanswered while
  a merge could close it. The fix and the answer end on different acts, so they are two Issues.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueKind#pickable` · `IssueService#requireKind` · `IssueService#update`
- **Tests**: `IssueValueSetsTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### ISS-I13 · An Issue of a chosen kind opening is notified through Notification's gate
- **Applies to**: a Work Issue created, a Question opened, a VOC registered, a QuFeed delivery's first response — not an
  old VOC moved in at startup, and not a QuFeed Issue opened by a delivery
- **Rule**:
  - On a Notification recipient of a Universe, a Universe Admin or System Admin standing in that Universe chooses one
    or more Issue kinds. Saving takes effect at once, needs no approval, and makes the saver this recipient's caller
    for Issue notifications; choosing no kind turns it off.
  - After an Issue of a chosen kind opens in that Universe, every recipient that chose its kind gets it once through
    Notification's gate, as that caller: the recipient's SQL conditions run as the caller (with no Request
    Attributes — never the opener's), then the duplicate window and the daily cap; the recipient's channel sends.
    The evidence is the Issue as a one-row table (ISS-I8 lists what it carries).
  - The gate's answer — sent, held or refused, and why — is recorded in Notification's recent notifications. Nothing
    is retried. Opening the Issue does not wait for it, and its failure never undoes the opening.
  - A QuFeed Issue counts as opening on each delivery's first response (ISS-I14), whether that response reopens the
    Issue or opens one where none exists; later responses to the same delivery send nothing.
  - Nothing is sent on answer, reply, comment, assignment or close.
- **Why**: some kinds — a VOC above all — want a person told the moment they open, and a second sending path would
  be a way around the recipient's conditions and caps. Running as the operator who chose, not the opener, keeps a
  reporter's identity from deciding where data goes. A VOC's answers and replies already show in the product on
  both sides (VOC-I12, VOC-I16). A QuFeed delivery is a record, not yet work; its first response is what QuFeed
  subscribers were told of before deliveries shared an Issue, so they are told at the same moment
  (ADR [p1xcde](../adr/p1xcde-sent-notifications-gather-on-one-qufeed-issue-per-recipient-and-trigger.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueOpenedNotifier#contentOf` · `IssueOpenedNotifier#onIssueOpened` · `NotificationSettingsService#saveIssueAlert` · `QuFeedThreadService#respondToNotification`
- **Tests**: `IssueOpenedNotificationTest` · `SentNotificationsGatherOnOneQuFeedIssuePerRecipientTest`
<!-- /generated -->

#### ISS-I14 · One recipient's Notifications are one QuFeed Issue, which keeps its kind
- **Applies to**: kind QuFeed
- **Rule**:
  - When an agent's Notification is sent to a recipient, that delivery is one comment on the open QuFeed Issue of the
    recipient. The comment is by the caller, the person the Notification ran as; its text is the recipient, time sent,
    caller, subject, message, table and SQL, cut at the body limit; and it keeps what was sent, apart from the text and
    in full: subject, message, the table's columns (shown and SQL names), every row sent, the answer's row count,
    recipient, time sent, workflow and caller. The message in both is what the recipient read, without the formatting
    tags the mail drew; a tag the mail showed as text stays text. Sending does not change the Issue's state.
  - With no open Issue for that recipient, the delivery opens one, by the caller, without a card, an
    assignee or a due date. A recipient's name is matched as Notification matches it, without regard to case.
  - The Issue closes when an operator closes it and when its recipient is deleted or renamed. A closed Issue takes no
    more deliveries: the next one opens a new Issue.
  - A response left through a delivery's response link (`notification.md`), a report, is a comment on the
    Issue holding that delivery, by the person who responded, and reopens it if closed, as that respondent. A delivery
    no Issue holds goes to its recipient's open Issue, or opens one by the respondent, and its comment
    carries the delivery's recipient, time sent, caller, table and SQL. A QuFeed Issue that one delivery's first
    response opened before deliveries shared an Issue keeps taking that delivery's responses.
  - A report's comment keeps the rows the respondent picked and links its VOC (VOC-A5).
  - An Issue holding deliveries and no response is not in a list that picks no kind; a list of kind QuFeed shows it.
  - The Issue-reading roles of the Universe read these Issues (ISS-A5) — the rows were read with the caller's rights
    and are now visible to every Issue reader there, the same scope a responded Notification's table already had; the
    Notification itself goes out without being filtered again by its recipients' rights (`notification.md`).
  - QuFeed is not a kind on the draft card or in `EditIssues` op `create`, and no edit changes an Issue to or from it.
- **Why**: an agent about to send a recurring Notification starts a fresh conversation each run and needs what it
  sent before, found by value, to analyse alongside the new rows or drop what it already said (ISS-C13); reading past
  Traces one turn at a time for this is slow and ends with workflow retention. What recipients follow and operators
  handle is one Notification's life, not one run, so its deliveries and responses gather in one Issue, one Issue number
  is spent on it, and closed means someone finished with it or it went away. A closed Issue takes no more deliveries
  because the person who closed it is done with what it held; new ones are seen in a new Issue, and late responses
  still reopen the one that holds their delivery. Before any response the Issue is a record no one has to act on, so
  it stays off the working list without being called done. The people who receive a Notification are rarely the ones
  who handle Issues, and what they say about it (a cause found, a repair awaited, a wrong value) is work operators
  follow on the list they already use. The rows stay in the comment because a response without them no longer says
  which rows it was about. The message drops its formatting tags because the Issue screen and `ReadIssues` show them
  as text: harder to read, and every read of a delivery longer by markup no reader needs. A response reopens because
  the respondent cannot: they rarely hold an Issue-handling role, and a closed Issue left closed hides a late response
  from the open list; the link expires seven days after sending, so reopening stays bounded, and an operator closes it
  again. A report still opens its own VOC Issue: the reporter is answered on that one. Widening the rows' readers to
  the Issue-reading roles is accepted because those roles already read the same table in the Issue once anyone
  responded, and in the turn's Trace (ADR [p1xcde](../adr/p1xcde-sent-notifications-gather-on-one-qufeed-issue-per-recipient-and-trigger.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueKind#pickable` · `IssueRepository#SEARCH_WHERE` · `IssueService#update` · `McpNotificationToolService#keepSent` · `NotificationResponseLink#notificationKey` · `NotificationResponseService#report` · `NotificationSettingsController#endThreads` · `QuFeedThreadService#endNotificationThreads` · `QuFeedThreadService#recordSentNotification` · `QuFeedThreadService#respondToNotification`
- **Tests**: `IssueValueSetsTest` · `NotificationResponseIssueTest` · `SentNotificationsGatherOnOneQuFeedIssuePerRecipientTest` · `TwoFirstDeliveriesToOneRecipientOpenOneIssueTest` · `TwoFirstResponsesToOneNotificationOpenOneIssueTest`
<!-- /generated -->

## 4. Contracts

#### ISS-C1 · Raise a draft card
- **When**: the agent calls `EditIssues` op `create` with a kind other than `QUESTION` (title and kind required; other fields and links optional)
- **Evaluation**: first matching row, top to bottom

| # | Condition | raise |
|---|---|---|
| 1 | the turn was opened with no person (a trigger's turn) | no (reject; the tool raises no card in such a turn, comments and Questions still write) |
| 2 | create's checks fail, including ISS-I5 and ISS-I6's link check | no (reject) |
| 3 | otherwise | yes, with the assignees to pick from |

- **Also**: on a channel with no screen (MCP and the like) the draft is asked of the person through the client, and nothing
  is written when the client cannot ask (MSF-C8).
- **Why**: a card stands only if it can create.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditIssuesHandler` · `IssueService#draft`
- **Tests**: none
<!-- /generated -->

#### ISS-C2 · Create
- **When**: the person confirms the draft card to create (ISS-I4)
- **Rule**: create from the card's fields; record opened, assigned and due date, via the agent when from the card.
  Discarding the card writes nothing.
- **Why**: confirming is the person's act.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueService#create`
- **Tests**: `IssueDraftCardCreatesOnceTest`
<!-- /generated -->

#### ISS-C3 · List
- **Applies to**: a Universe's Issue list
- **Rule**: filter by state (default open), kind, form (Question, Work), assignee (me, none, a person), creator,
  due date (overdue, within 7 days, none), title, and an open VOC Issue's turn (operator's, reporter's; VOC-I16), which
  each open VOC Issue also shows. Order by recently updated (default), due date (none last), newest. Comments,
  links and a VOC Issue's answers and replies are updates. System Admin's list spans every Universe (ISS-I1). The
  default open is the Issue screen's; the `ReadIssues` list reads both states unless one is given, so an answered
  (closed) Question stays in what it reads.
- **Why**: it is the work list.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueRepository#search` · `IssueService#search` · `ReadIssuesHandler`
- **Tests**: `IssueDueFilterBoundaryTest` · `IssueOpenerCandidatesTest`
<!-- /generated -->

#### ISS-C4 · Edit
- **When**: title, kind, assignee or due date is edited
- **If all**:
  - the field is in the request
  - its value differs
- **Then**: edit it and record one line
- **Otherwise**: leave it; record nothing
- **Also**: a kind change to or from VOC or QuFeed is rejected (ISS-I12, ISS-I14). An applied edit card runs this
  same edit (ISS-C11).
- **Why**: one line per real change (ISS-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: `Issue` · `IssueService#update`
- **Tests**: `NotificationResponseIssueTest`
<!-- /generated -->

#### ISS-C5 · Comment
- **When**: someone comments
- **If all**:
  - it is not empty
- **Then**: comment; the agent's `EditIssues` op `comment` does so with no card, via the agent.
- **Otherwise**: reject
- **Also**: on a VOC Issue a comment stays among operators; its reporter never sees it (VOC-I17).
- **Why**: progress adds to no one's work (ISS-A1).

<!-- generated: spec-links — do not edit -->
- **Code**: `EditIssuesHandler` · `IssueController#comment` · `IssueService#comment` · `UniverseScope#actor`
- **Tests**: none
<!-- /generated -->

#### ISS-C6 · Link
- **When**: a target is linked
- **Evaluation**: first matching row, top to bottom

| # | Condition | link |
|---|---|---|
| 1 | the Branch or Pull Request is another Universe's | no (reject, ISS-I6) |
| 2 | the same target is already linked the same way | no, silently: the call succeeds and records nothing |
| 3 | the same Branch is linked the other way (closes, ref) | yes, in its place: the old link is unlinked |
| 4 | otherwise | yes; an empty name becomes the Branch name (Pull Request title) |

- **Also**: the same link can also be made from a Pull Request, not only from the Issue screen. Opening one lets the
  person pick any number of open Issues to close and to ref; a VOC Issue may be ref only (ISS-I6). The Issues linked to
  a Pull Request, closing or ref, can be seen and linked or unlinked there. A link failing after the Pull Request opens
  leaves it open, and the person is told to link it there.
- **Also**: an applied edit card runs this same link (ISS-C11).
- **Why**: one target is one link; as on GitHub, adding what is already there changes nothing, and a closing link
  together with a ref to the same Pull Request would say one thing and do the other. Work is usually linked as the Pull Request
  opens, where the person knows which Issues it resolves.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController#linked` · `IssueService#draft` · `IssueService#link` · `IssueService#linkedTo` · `IssueService#resolveLink`
- **Tests**: `IssueClosesWhenLinkedBranchMergesTest` · `IssuePullRequestRefDoesNotCloseTest` · `PullRequestIssueChoicesAreTheBranchUniversesOpenIssuesTest`
<!-- /generated -->

#### ISS-C7 · Close and reopen
- **When**: someone closes or reopens
- **Evaluation**: first matching row, top to bottom

| # | Condition | close | reopen |
|---|---|---|---|
| 1 | close **and** it is a VOC Issue | as VOC-C10: yes when open, in either turn, with or without an answer | — |
| 2 | close **and** the Issue is open | yes, with the reason (default Completed); a remark is commented first | — |
| 3 | reopen **and** it is an answered Question | — | no (reject) |
| 4 | reopen **and** the Issue is closed | — | yes, a VOC Issue too |
| 5 | otherwise | no (reject) | no (reject) |

- **Why**: a repeat is a mistake, not a change. A VOC Issue closes like any Issue, and its reporter's screen tells
  them when it closed unanswered (VOC-C11); reopening one only adds work. An answered Question
  keeps its answer (ISS-I10), so reopened it would wait for an answer it cannot take and hold a place under the
  waiting-Question cap (SUR-I3).

<!-- generated: spec-links — do not edit -->
- **Code**: `Issue#close` · `IssueController#close` · `IssueService#close` · `IssueService#reopen`
- **Tests**: `QuestionIssueIsAnsweredOnceByPickingTest` · `VocIsAnIssueTest`
<!-- /generated -->

#### ISS-C8 · Open Issues assigned to me
- **Applies to**: the caller
- **Rule**: the count of open Issues assigned to the caller; the assignment indicator shows it (ISS-I8).
- **Also**: unassigned open VOC Issues in operator's turn (VOC-I16) in the caller's scope light the same indicator of a
  caller who holds an Issue-handling role (an Auditor answers no VOC, ISS-A5, so a waiting VOC is never its turn), and the
  Issue list's "assigned to me" view lists them with the Issues assigned to the caller: an unassigned VOC is every
  operator's turn, so the view would otherwise be empty while a reporter waits, and a pointer to another
  filtered list would put the queue behind a second step. A VOC Issue in reporter's turn is never in the count. An
  assigned VOC Issue is its assignee's alone: it is in that person's view (as any assigned Issue, in reporter's turn
  too) and in no one else's; it is in that person's count only in operator's turn, and it is
  never counted twice. `ReadIssues` lists the same view with assignee `me` and `withOpenVoc`. An unassigned VOC Issue in reporter's turn is in no one's view. An unassigned open Work Issue (or any other non-VOC kind) is in neither the
  view nor the count: nobody is waiting on it, so it is no one's turn, and it is found with the assignee filter "none"
  (ISS-C3).
- **Why**: an assignment is noticed inside the product, and so is a reporter waiting for an answer. A VOC waiting on
  its reporter asks nothing of an operator; counted, it would keep the indicator lit with nothing to do. Taken out of its
  assignee's view as well, it looked to that person like an open VOC of theirs had vanished, so the view keeps it and
  only the indicator leaves it out. An unassigned Work
  Issue has no one waiting, so listing it under "assigned to me" would make the view a queue of everything unowned.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController#assignedCount` · `IssueRepository#REPORTER_TURN` · `IssueService#countOpenAssigned` · `IssueService#countOpenVoc` · `ReadIssuesHandler`
- **Tests**: `ReadIssuesHandlerTest` · `SentNotificationsGatherOnOneQuFeedIssuePerRecipientTest` · `VocIsAnIssueTest` · `WaitingVocCountsOnlyForHandlersTest`
<!-- /generated -->

#### ISS-C9 · Universe dissolution
- **When**: a Universe is dissolved
- **Then**: delete its Issues with timelines, links and bodies (a QuFeed Issue's kept sent content included), and with
  each VOC Issue its reporter-side record, in the same step
- **Otherwise**: —
- **Why**: they belong to it (ISS-I1). A reporter-side record left behind points at no Issue: the reporter still
  sees the VOC in their list but can neither read its Conversation nor reply.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueService#deleteUniverse` · `IssueTeardown#deletions`
- **Tests**: `TeardownStepsDoNotDependOnFeatureFlagsTest` · `UniverseTeardownTest`
<!-- /generated -->

#### ISS-C10 · Raise an edit card
- **When**: the agent calls `EditIssues` op `edit` (the Issue required; fields to change and targets to link optional)
- **Evaluation**: first matching row, top to bottom

| # | Condition | raise |
|---|---|---|
| 1 | the turn was opened with no person (a trigger's turn) | no (reject; the tool raises no card in such a turn, comments and Questions still write) |
| 2 | the Issue is not in the conversation's Universe (ISS-I1) | no (reject, as not found) |
| 3 | edit's, link's, unlink's, close's or reopen's checks fail, including ISS-I5, ISS-C4's kind rule, ISS-I6's link check, a link that is not on the Issue and reopening an answered Question | no (reject) |
| 4 | every field equals its current value, the Issue is already in the state asked, every target is already linked and no link is removed | no (reject) |
| 5 | otherwise | yes, with only the fields that change, the state change, the targets not yet linked and the links to remove |

- **Also**: on a channel with no screen (MCP and the like) the edit is asked of the person through the client, and nothing
  is written when the client cannot ask (MSF-C8).
- **Why**: a card stands only if applying it changes something, and shows only what it changes.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditIssuesHandler` · `IssueService#editDraft`
- **Tests**: `IssueEditCardTest`
<!-- /generated -->

#### ISS-C11 · Apply an edit card
- **When**: the person applies the edit card
- **Evaluation**: first matching row, top to bottom

| # | Condition | apply |
|---|---|---|
| 1 | a field the card would change now differs both from its value when the card was raised and from the card's new value | no: nothing is written, and the card names those fields |
| 2 | otherwise | yes: reopen, edit (ISS-C4), link (ISS-C6), unlink and close as the card shows, in that order, each recorded via the agent; a field or state already at its new value and a link already removed are skipped |

- **Also**: discarding the card writes nothing. Closing a VOC Issue this way sends its reporter nothing (VOC-C10).
- **Why**: applying is the person's act on what the card shows; someone else's later change is not undone by a card
  raised before it. Skipping what is already done lets a card that failed half-way be applied again. Reopening first
  and closing last keeps the card's edit lines from trailing the close on the timeline.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueService#close` · `IssueService#link` · `IssueService#reopen` · `IssueService#unlink` · `IssueService#update` · `McpPersonDecision`
- **Tests**: `IssueEditCardTest` · `McpPersonDecisionTest`
<!-- /generated -->

#### ISS-C12 · Amend or remove a comment
- **When**: someone amends or removes a comment
- **If all**:
  - it is a comment on an Issue in the caller's scope (ISS-I1)
  - the caller wrote it
  - for amend, the new text is not empty
- **Then**: amend replaces the text and remove takes the comment off the timeline; neither records a line.
- **Otherwise**: reject
- **Also**: an answer to a Question, an answer to the reporter and a reporter's reply are not comments and are never
  amended or removed. The agent amends or removes one only by a card (`EditIssues` op `comment` with the comment's id) that the
  author presses; in a turn no person is present for it raises none.
- **Why**: only the author knows what they meant to say; no one else's word is changed under their name.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController#amendComment` · `IssueController#removeComment` · `IssueService#amendComment` · `IssueService#removeComment`
- **Tests**: `CommentIsAmendedAndRemovedOnlyByItsAuthorTest` · `IssueCardToolsWriteOnlyOnAPressTest`
<!-- /generated -->

#### ISS-C13 · ReadIssues finds what was sent, by value, in QuFeed Issues
- **When**: `ReadIssues` is called with view `sent` or `sentIssues`, by the agent
- **Rule**:
  - The unit is a delivery, not an Issue (ISS-I14).
  - `sent` with values: for each value, the number of deliveries whose kept rows hold a cell exactly equal to it
    (no partial match), the first and last time sent, the Issue of the last, its caller and the matching row. A
    column, by its shown name or its SQL name, narrows the search to that column. A value never sent counts 0. Subject
    and message are not searched.
  - `sent` without values: one page of the Universe's deliveries, newest first, with each one's response count and the
    total, paged as the Issue list is.
  - Recipient and a range of days sent filter both.
  - `sentIssues`: for each Issue, its deliveries in the range of days, newest first, each as sent (subject, message,
    columns, rows, cut or not) with its responses, and the other comments of that range, at most a page of the latest.
    One response carries only whole deliveries that fit in it, at most a page; each Issue begins with the total, which
    deliveries came back and, when more remain, the continuation point (the Issue, how many to pass over, the range)
    that the next call passes back. A delivery is never cut to fit, except the first of a response that alone does
    not fit, which the general cut of a long response splits. An Issue with no delivery (opened by a
    response) gives its body and comments instead, and is cut only when it comes first and alone does not fit.
    Everything an Issue adds counts toward what fits; the Issues a response has no room left for are not begun, and
    the response names them in a continuation point of its own, before the Issues it carries.
  - The turn's person holds an Issue-reading role in its Universe
    (ISS-A5); otherwise the call is rejected as the Issue screen rejects it.
- **Why**: the agent about to send asks "did I send this item before, when, and what was said?", which a value
  answers in any business domain without a declared key column. The current state of an item comes from the data,
  not from here. An Issue fed every weekday holds hundreds of deliveries, so reading one is a window, not the whole
  Issue. The window is cut at whole deliveries and says where to read on before the deliveries: cut at a character
  count instead, the agent got broken JSON whose note that more remained came last and was cut off, did not read on,
  and sent again what it had already sent (#7787).
  The words cannot be kept apart from the other comments: a QuFeed Issue opened per delivery holds its responses as
  plain comments (ADR [p1xcde](../adr/p1xcde-sent-notifications-gather-on-one-qufeed-issue-per-recipient-and-trigger.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `QuFeedLookup#read` · `QuFeedLookup#search` · `QuFeedThreadService#sentLines` · `QuFeedViews#read` · `ReadIssuesHandler` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `QuFeedLookupTest` · `SentNotificationsGatherOnOneQuFeedIssuePerRecipientTest`
<!-- /generated -->

#### ISS-C14 · The Inbox's Question screens
- **Applies to**: the address an Issue's notification names, and answering a Question from a screen
- **Rule**:
  - One Issue opens at its own address. A Question shows its question, header, target and options, its evidence (the aggregate SQL and its result rows), who opened it and its assignee, and, once answered, the answer received with the agent run and the Branch that came of it (ISS-I11). An Issue of another form opens a plain notice that says where it is handled.
  - The answer queue steps through the Universe's open Questions, oldest first, one at a time, with how far the person has got and, at the end, what became of each. A Question the person skipped can be taken up again; skipping writes nothing. The keys are 1–4 to pick, T for the free answer, Enter to answer and S to skip.
  - Answering is ISS-I10, passing a Question on is an edit of its assignee with an optional note as a comment, and closing it as wrong is a close as Not planned with the reason as its comment (ISS-C7). Each is asked of the person before it is written (MSF-SC21), and a refusal is quvi-data's, shown as it is written.
  - Only a person who can edit the Semantic Layer is given the handles to answer; any other reader sees the open Questions listed, not stepped through (ISS-A5). A pick or a free answer not yet sent is unsaved work: leaving asks first.
- **See**: ISS-I10 · ISS-A2 · MSF-SC21 · SHL-C2
- **Why**: a notification, and the text the agent leaves in an Issue, carry the Issue's address, and it must open where the person already is. The people who answer are not in a conversation when a Question reaches them, and they answer several at a time, so one card at a time with keys is faster than opening each Issue.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpQuestionTools` · `quvi-web/frontend/src/inbox/AnswerQueue.tsx` · `quvi-web/frontend/src/inbox/IssueScreen.tsx` · `quvi-web/src/main/java/com/daquv/quviweb/apps/ShellRouteController.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### ISS-A1 · Every Issue write by card, except a new comment
- **Applies to**: the agent's writes
- **Rule**: create, edit (including link, unlink, close and reopen), answering a Question or a reporter, and amending or
  removing a comment need a card the person presses; posting a comment does not.
- **Why**: create and edit add to or change others' work (an assignee, a due date); a comment records progress, which
  by card would wait for a confirmation.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditIssuesHandler` · `IssueService#draft` · `IssueService#editDraft`
- **Tests**: `IssueCommentReturnsThePostedCommentTest`
<!-- /generated -->

#### ISS-A2 · Close, unlink and answer through the agent only as the card the person presses
- **Applies to**: the agent
- **Rule**: the agent reads Issues, continues the work and comments, and links an Issue to the Branch it opens for that
  Issue's work (SV-I27, ISS-C6) at once. Closing, reopening, removing a link, answering a Question and answering a VOC
  Issue's reporter it only raises as a card (ISS-C10, ISS-I10, VOC-C2); the Issue screen does the same on the same path
  (`ui_ux.md` UX-I20).
- **Why**: closing ends the work for everyone, removing a Branch link stops its merge from closing the Issue, an answer
  to a Question is recorded as the answerer's and may be the ground of an edit, and an answer to a reporter reaches someone outside
  the operators and cannot be withdrawn — each is the person's act on what the card shows, not the agent's. Keeping them
  off the agent made the person copy into the screen what the conversation already held (the answer drafted, the reason
  just discussed). The link to its own Branch needs no card: it changes nothing a person set, and it is how a merge finds
  the Issue its work closes.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConfirmCardApplyService` · `EditIssuesHandler` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

#### ISS-A4 · Issues have their own table, not text store JSON
- **Applies to**: Issue storage
- **Rule**: only long text (bodies, comments, a Question's options, evidence and answer as one JSON, a VOC Issue's
  VOC record — VOC id, reporter, Trace turn, session and utterance — as one JSON, and what a QuFeed delivery comment
  keeps of what was sent) is in the text store. The form is told by the opening line of the timeline (a Question's
  starts with `question:`), not a column; so is a QuFeed Issue's recipient, and a QuFeed comment's
  delivery (sent or responded to) is told by that line's mark.
- **Why**: filtering by assignee, state and due date, and finding a merged Branch's Issues, need columns. A Question
  is still an experiment (`survey.md`), so it adds no column; the opening line already is one. A VOC record is only
  read back with its Issue, never filtered or joined on — the reporter is also the Issue's creator and the Trace turn
  is also a link, and those carry the filters — so it adds no column either.

<!-- generated: spec-links — do not edit -->
- **Code**: `Issue` · `IssueEvent` · `IssueLink` · `quvi-data/src/main/resources/db/changelog/v2.16.5/001-create-quvi-issue.xml`
- **Tests**: none
<!-- /generated -->

#### ISS-A5 · Auditor reads Issues and leaves words; Access Admin does not see them
- **Applies to**: Auditor, Access Admin
- **Rule**: an Auditor reads its Universe's Issues, comments on them and opens Questions through the agent; it does not
  create a Work Issue, take or change an assignee, due date, kind, title or link, close, reopen or answer, and is no
  assignee candidate. An Access Admin sees no Issue.
- **Why**: the Auditor reads the record of who fixed what and why, and asking on that record changes nothing in it;
  handling is the Universe's Semantic Layer work. Access Admin does none of either.

<!-- generated: spec-links — do not edit -->
- **Code**: `IssueController#requireHandler` · `IssueController#requireReader` · `IssueService#READERS` · `ToolAccess`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Connecting to an outside tracker such as GitHub**: ISS-I8.
- **Several assignees, labels, milestones**: one person, three kinds; real data decides.
- **The model creating or closing Work Issues**: a person creates (ISS-I3); a person or merge closes (ISS-I6). The
  model opens only Questions (ISS-I9), and a person's answer closes them (ISS-I10).
- **Deleting an Issue**: close a wrong one as Not planned; deleting loses the timeline. The one exception is a
  withdrawn VOC, whose VOC Issue goes with it (VOC-C8).
- **Closing a Work Issue when an Eval Case, VOC or Suggestion it links is handled**: the work has not gone into
  operation.
- **Closing keywords in a Pull Request's description (`Closes #N`)**: a link is picked, not parsed from text.
- **Relations between Issues (sub-issue, blocked by)**: a link points at work, not at another Issue.

## Appendix

### Open questions

- Existing deployments' agent node gets the new tools only when attached on the Agent screen; whether to
  attach by default is decided with the deployment's tool count (Deferred cost).
- Whether an overdue Issue is signalled other than by the assignment indicator.
- Where an Issue of another form than a Question (a Work Issue, a VOC Issue, a QuFeed Issue) opens on a platform that draws no Inbox list: the address names it, and today the screen only says where it is handled (ISS-C14).
