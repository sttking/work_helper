# Suggestion — Business Intent

> ID prefix: SG
> Related: ADR [y4hd9k](../adr/y4hd9k-answering-agent-suggests-console-agent-applies.md) (the answering agent
>   suggests, the agent applies), ADR [zzypv8](../adr/zzypv8-a-person-presses-the-card-that-judges-a-suggestion-or-gold-candidate.md)
>   (a person judges on the card the agent raises; an Eval Case Suggestion uses the Eval Case's fields),
>   ADR [dgdkku](../adr/dgdkku-suggestions-screen-applies-and-dismisses-quvibot-card-stays.md) (the Suggestions
>   screen applies and dismisses too; the card stays),
>   ADR [r7gq4m](../adr/r7gq4m-gold-candidates-retire-new-test-cases-come-as-suggestions.md) (Gold Candidates retire;
>   new Eval Cases come only as Suggestions), ADR [pve2l8](../adr/pve2l8-prospector-reads-signalled-turns-and-leaves-suggestions.md)
>   (Prospector reads finished turns and leaves Suggestions),
>   `eval_infrastructure.md` (where an Eval Case registers), `universe.md` (where Prospector settings live),
>   `agent_custom_context.md`
>   (Memory and Skill ownership, on/off), `sl_version.md` (Branch writes, merge), `ui_ux.md` (surface placement).

## 1. Purpose / Why

While asking, users settle things: they answer AskUserQuestion or say it outright. Some of it is a **definition
always true in this organization**, not just for this question: a term ("recent means the last 3 months"), a code
value and its default handling ("status 02 is closed; always leave it out of account counts"), an aggregation
convention ("sales are by supply value"). It is in neither the Semantic Layer nor custom context, so the agent asks
the next person again, and the answer ends with that conversation.

Here **the answering agent suggests that definition as an edit tool call, and an operator applies it, running
it on a Branch**: on the Suggestions screen when nothing needs fixing, or on the card the agent raises after refining
it in conversation. It lands where the agent already reads on every question (the Semantic
Layer, universe-owned custom context), written by a hand that exists (the operator edit tools). This domain adds **the
Suggestion's path** from conversation to that hand, and its queue. New Eval Cases come the same way: questions whose
conditions the user settled so the right answer can be told; an agent calling the operator tools over MCP, which has no screen to draw
a card on, leaves its Eval Case Suggestions here too — a new case, and a change or deletion of an existing one.
**This queue is the only way Gold enters from conversation**; the agent may write the Gold SQL, and it must run before a person can register it (SG-I15). A person
judges: only the organization's people can tell what is right by its standard, and behind the answering agent stands
the asker, not an operator.

The answering agent sees only its own turn. What happens after it (the user saving the SQL, editing it before keeping
it, reporting a VOC) and what repeats across turns, it cannot see. **Prospector** reads finished turns and leaves
Suggestions into the same queue, by the same Suggest tools, as the person whose trigger runs it (SG-I24). It judges
nothing: a person still judges every Suggestion.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| Unjudged | Left by the answering agent (or by an agent over MCP) or Prospector, not yet judged. Every Suggestion starts here. |
| Applied | A person applied it on the Suggestions screen or a judgment card and the call (or a refined one) ran on a Branch, which stays. |
| Discarded | Judged not to apply; the reason, when one was given, stays. |

### Actions

| Action | Meaning |
|---|---|
| suggest | Add an Unjudged Suggestion through a Suggest tool; nothing else changes. |
| refuse | A Suggest tool turns a call down, returning why. |
| list | Show the queue, filtered by state, kind and source and ordered (SG-C2). |
| raise | The agent puts one Suggestion's judgment card in the conversation; writes and closes nothing. |
| apply | Runs the call shown on the Branch where it was applied, as the person who applied it (SG-I2). |
| discard | Sets the Suggestion Discarded, with the discarding person's reason if one is given (optional, SG-I12). |
| answer again | Give the person who disputes an answer a corrected one, in the same conversation. |
| ask the owners | Put the matter before the people an Ask Order names (ASK-I11). |
| talk it over | From the screen, a person hands a Suggestion to the agent to look at together; it only prepares the request for the person to send, and judges nothing. |

### Other terms

- **operator**: a curator (`auth_and_roles.md`): System Admin, Universe Admin or a Semantic Layer level. It is the
  gate on judging; an Auditor lists and raises cards but does not judge (SG-I11). Applying also needs what the call's own edit tool needs, checked by that
  tool and not by this gate: Semantic Layer Editor for a Semantic Layer or Eval Case write (AR-I1). Not the glossary's
  `Operator`, the person designated for runs no person triggered.
- **Suggestion**: one unapplied edit the answering agent, Prospector or an agent over MCP left: a Semantic Layer or context edit tool name
  and its arguments (or `SuggestAddEvalCase`, `SuggestEditEvalCase` or `SuggestDeleteEvalCase` and an Eval Case's
  fields), the target, the reason, the user's words it rests on, and the source conversation excerpt.
- **Source**: who left a Suggestion: the answering agent during the turn, an agent calling over MCP (whatever its
  person may write), Prospector after the turn, or the agent for a person who cannot write that definition (MSF-I15), with that person as author.
  Shown and filtered, never weighed.
- **Prospector**: the Product skill that reads finished turns and leaves Suggestions and Detections, run by a
  Conversation Trigger in its owner's conversation (SG-I24). This spec covers its Suggestion share; what it reads for
  Detections is `anomaly_watch.md`'s.
- **Suggest tool**: an answering-agent tool, one per operator edit tool, named by prefixing `Suggest` to its pair
  (`EditColumn` → `SuggestEditColumn`): expression add/edit/delete, column and table description edit, join
  add/edit/delete, context add/edit/delete. Arguments are the pair's minus the confirmation flag, plus the reason
  and the user's words. An Eval Case Suggestion uses the operator tools' `SuggestAddEvalCase`, `SuggestEditEvalCase` or
  `SuggestDeleteEvalCase` as they are, same tool and schema.
- **Kind**: what applying a Suggestion changes, derived from its tool and never stored: Eval Case, Semantic Layer
  or Context.
- **Action**: how applying changes it — add, edit or delete — derived from the tool's verb and never stored. It
  cuts across every kind: expression, join and context have all three, an Eval Case has all three.
- **Signal**: a mark a user left on an answer while doing their own work — saving its SQL as a query or using it as a
  report dataset, as is or edited. Recorded per turn in the signal ledger; it orders, never decides (SG-I16, SG-I17).
- **Batch**: the Unjudged-or-judged Suggestions one MCP session left, when there are two or more. A view derived from
  the list and never stored; only Suggestions whose source is MCP form one, because the workflow of any other source is
  a single turn. Judging stays one Suggestion at a time (SG-A9).
- **Run check**: running a new Eval Case Suggestion's Gold SQL on a Branch, the way ExecuteSql runs it.
- **Target**: the expression, column, table or context name a Suggestion aims at; for an Eval Case, its
  question — a new case's, or the existing case's question when the Suggestion was left (not its number: deletion
  renumbers, and a row's identifier differs on every Branch). **Same target**: Unjudged Suggestions aiming at the same name or question, counted together even across
  tools. Similar wording is not considered.
- **judgment card**: the card (`ReviewSuggestion`) the agent raises to judge one Suggestion: the target's current
  value → the value to set, the reason, the user's words, apply and discard, and a discard reason the agent
  may propose (SG-C3).

## 3. Invariants

#### SG-I1 · Nothing changes until a person applies
- **Applies to**: every Suggestion
- **Rule**: a Suggestion changes nothing before a person applies it. Suggestion and people counts on a target are
  only a sort key, never grounds to apply: no count makes one go in automatically or skips judging.
- **Why**: an applied sentence changes everyone's answers in that Universe. A wrong description is worse than
  none: the agent trusts it and the wrong answer looks sound. Definitions piling up without a person are repeatedly
  observed to improve answers less than ones a person chose. A signal holds no promotion authority either (SG-I17).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSuggestionService#suggestEdit` · `SuggestionReviewService#list` · `SuggestionStore#append`
- **Tests**: `SuggestionNeedsAPersonTest`
<!-- /generated -->

#### SG-I2 · Applying runs the edit on the Branch where it was applied, never on main
- **When**: a person applies a Suggestion on the Suggestions screen or a judgment card
- **Evaluation**: first matching row, top to bottom

| # | Condition | apply |
|---|---|---|
| 1 | the edit tool shows what else changes and asks for confirmation | nothing is written; the person is asked again with that list |
| 2 | the run fails | stays Unjudged |
| 3 | otherwise | becomes Applied, recording the judgment, the Branch name and the person who applied it |

- **Also**: it runs the same-name edit tool on the Branch where it was applied (the conversation's Branch for a
  card, the Branch the person is working on for the screen; applied on main, the person chooses a Branch to write to
  (SV-C16), and a Branch with an open PR cannot be chosen), so that tool's checks, Audit Log and Pull Request approval apply unchanged. The stored arguments run as they are: the
  card's current value is material for judging, not a condition for running. It never writes main; operation is
  reached only by Pull Request and merge. A new Eval Case Suggestion is applied by registering it on that Branch; a
  Suggestion to change or delete one finds the case on that Branch again by the question it was left with, writes only
  the fields that still differ, and writes nothing — staying Unjudged with the reason — when the case is gone or
  reworded, or already has the values.
- **Why**: the Semantic Layer and universe-owned custom context are on the version axis, with no direct edit of
  main (SV-I1 · SV-I13). One edit is one Branch diff line, so a person sees it before merge and reverts that line if
  it is wrong.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReviewSuggestionHandler` · `SuggestionApplyService#apply` · `SuggestionApplyService#writableBranch`
- **Tests**: `ASuggestionClosesOnlyWhenItsEditRanTest` · `EditContextHandlerTest` · `McpPersonDecisionTest`
<!-- /generated -->

#### SG-I6 · Personal preference and this question's choices are not Suggestions
- **Applies to**: what the answering agent suggests
- **Rule**: never one person's viewing taste (unit, decimals, sort, column order, chart shape) or this question's
  range (period, subject); and personal custom context is never suggested to the user.
- **Why**: a preference raised to an organization rule changes everyone's answers by one person's taste.
  Registering personal custom context is its owner's explicit act (`agent_custom_context.md`).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSuggestionService` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

#### SG-I7 · The user is never asked, and never sees a Suggestion
- **Applies to**: the answering agent, Prospector and the user's screen
- **Rule**: the agent never asks the user anything to make a Suggestion; its material is only what the user already
  left doing their own work. The user's screen shows no Suggestion, and the agent never says a definition changed.
- **Also**: on quring, when a user disputes an answer and an Ask Order puts the Suggestion before the definition's
  owners (SG-I25), the user is told that the owners are asked and what they decided. They are still asked nothing to
  make it.
- **Why**: asking gathers no sample, skews by who replies and only burdens the user, as with signals (SG-I16).
  Judging what the organization's definition is belongs to the operator.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SG-I10 · The excerpt holds only what the user said
- **Applies to**: a Suggestion's source conversation excerpt
- **Rule**: it holds the question, AskUserQuestion and its answer, and never the answer's result values.
- **Why**: judging needs what the user settled; result rows are customer data with no reason to leave the Universe.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSuggestionService`
- **Tests**: `SuggestionNeedsAPersonTest`
<!-- /generated -->

#### SG-I11 · Curation readers see Suggestions of their Universe; operators judge them
- **Applies to**: a Suggestion and the person listing or judging it
- **Evaluation**: first matching row, top to bottom

| # | Condition | list | apply | discard |
|---|---|---|---|---|
| 1 | the Suggestion's Universe (the one its source turn answered in) is not the person's | no | no | no |
| 2 | the person is an operator | yes, and raise its card | yes | yes |
| 3 | the person is an Auditor | yes, and raise its card | no | no |
| 4 | otherwise | no | no | no |

- **Also**: over MCP, asking for the card of a Suggestion the person may not judge fails the call, so a client that put the decision to them knows that nothing was decided.
- **Why**: the Semantic Layer, universe custom context and Eval Cases a Suggestion applies to are per Universe. The
  Auditor reads the queue as a record; judging changes what the agent reads, which is curation.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListSuggestionsHandler` · `SuggestionController` · `SuggestionReviewService#require` · `SuggestionStore#listUniverse`
- **Tests**: `McpPersonDecisionTest` · `OnlyAnOperatorJudgesASuggestionTest` · `SuggestionNeedsAPersonTest`
<!-- /generated -->

#### SG-I12 · A Suggestion is judged once; a discard reason is optional
- **When**: a judgment is requested
- **Evaluation**: first matching row, top to bottom

| # | Condition | apply | discard |
|---|---|---|---|
| 1 | the Suggestion is Applied or Discarded | no | no |
| 2 | otherwise | yes | yes |

- **Also**: a discard keeps the reason when one is given; none is required, on the screen or on a judgment card.
- **Why**: changing a judgment means fixing the target's content, on a Branch. A reason helps whoever next sees a
  Suggestion on that target, but an obvious discard has nothing to say, and asking for one there only slows the queue
  down. Where the reason was just talked over, the judgment card offers it ready to keep (SG-C3).

<!-- generated: spec-links — do not edit -->
- **Code**: `SuggestionApplyService#apply` · `SuggestionApplyService#dismiss` · `SuggestionReviewService#resolve`
- **Tests**: `ASuggestionIsJudgedOnceUnderConcurrentPressesTest` · `SuggestionNeedsAPersonTest`
<!-- /generated -->

#### SG-I13 · A Suggestion has the shape the operator edit tool takes
- **When**: a Suggest tool is called
- **Evaluation**: first matching row, top to bottom

| # | Condition | suggest | refuse |
|---|---|---|---|
| 1 | a new Eval Case lacks its question, Gold SQL **or** reason | no | yes |
| 1a | an Eval Case change or deletion lacks the case's question **or** reason | no | yes |
| 2 | an edit lacks the edit tool's name, the arguments that point at the target **or** reason | no | yes |
| 3 | otherwise | yes | no |

- **Also**: Suggest tools are opt-in: only an operator attaching them to the answering agent's node, or a person
  running Prospector (SG-I24), makes them run. That is not the only source: `SuggestAddEvalCase`, `SuggestEditEvalCase` and
  `SuggestDeleteEvalCase` called over MCP leave their Suggestion in the same queue, with no conversation
  excerpt — unless the person confirms them on a card instead (MSF-C11). An edit left over MCP goes there the same way, under its MCP session. A deletion keeps the case's question and Gold SQL as they were, so the queue still says what was meant to go
  after the numbers have changed; a deletion of several cases leaves one Suggestion per case, each judged on its own.
  An edit carries no Access Rules, Masking or key names: the answering agent and Prospector do not read them, so they cannot propose them, and those change only on the operator's card. On MCP's
  one door, the edit tool and its Suggest tool are one name: the server decides
  whether a call writes or leaves this Suggestion (MSF-OD6), and the Suggest tool's name is still accepted. When
  attaching makes the node's
  tools many, Suggest tools are Deferred; the tools answering uses every time stay Resident.
- **Why**: applying runs the call, so one shape makes what a person read what runs. One Suggest tool per edit
  tool lets the model fill arguments from its pair's schema; a free-form field catches a wrong shape only later.
  They ride an agent run on every question, so the deployment chooses that cost and Deferred cuts it.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSuggestionService#suggestEdit` · `AgentSuggestionService#suggestEvalCase` · `ToolDeferral`
- **Tests**: `AnEditSuggestedOverMcpReachesTheQueueTest` · `SeveralEvalCasesAreSuggestedForDeletionInOneCallTest` · `SuggestToolsMirrorTheirEditToolsTest` · `SuggestionNeedsAPersonTest`
<!-- /generated -->

#### SG-I14 · A person applies or discards, on the screen or on the card, and that person judges
- **When**: a Suggestion would be closed
- **If all**:
  - it is an apply or discard a person made on the Suggestions screen or on a judgment card the agent raised
- **Then**: apply or discard as the person chose; that person is the one who judged
- **Otherwise**: nothing closes. The agent only raises cards and has no tool that closes a Suggestion
- **Also**: the two outlets take one server path, so checks, Branch and confirmation do not diverge, and show the
  same thing: an edit's current value → new value, a new Eval Case's full question and Gold SQL. The screen serves
  Suggestions with nothing to fix; the card serves ones refined in conversation, and the conversation may go on
  before the card is judged. This is a stated exception to UX-I1.
- **Also**: what a card would show, and the run of a new Eval Case's Gold SQL on the Branch the person stands on, can be
  read without raising a card: `ReviewSuggestion` with a preview writes and closes nothing and needs no person present.
  The card's content is read by everyone who reads the queue, the Gold SQL run only by those who judge.
- **Why**: if a model records the judgment, its reading of the operator's words becomes the judgment; a model
  saying it "asked" is not control. Both outlets show what a person agrees to before judging, with the same
  arguments that run. Sending every Suggestion through conversation made a finished one a hand-over each, though
  there was nothing to do there (ADR dgdkku).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReviewSuggestionHandler` · `SuggestionApplyService#card` · `SuggestionController`
- **Tests**: `ASuggestionClosesOnlyWhenItsEditRanTest` · `AnEvalCaseSuggestionOverMcpIsAppliedOnThePersonsConfirmTest` · `ReviewSuggestionPreviewTest`
<!-- /generated -->

#### SG-I15 · A new Eval Case registers only if every Gold SQL in it runs on that Branch
- **When**: a person applies a new Eval Case Suggestion on its card
- **Evaluation**: first matching row, top to bottom

| # | Condition | apply |
|---|---|---|
| 1 | the Gold SQL, an alternative Gold SQL or a follow-up turn's Gold SQL does not run on the card's Branch | no — nothing registers; stays Unjudged, returning which one and why |
| 2 | otherwise | yes (SG-I2) |

- **Also**: the agent may have written the Gold SQL; running is the only machine check, and whether it is right is
  the person's. It runs the way ExecuteSql runs, with the same gate and masking, the Branch's Semantic Layer
  resolving names. The screen runs the stored Gold SQL by Suggestion number for the person to see before handing
  over; the SQL never comes from the request. An Eval Case edit Suggestion runs only the Gold SQL it changes. The run
  checks a Gold the agent may have written, so the Eval Cases screen's own registration and edit, where a person
  writes the Gold, do not run it; every other judgment of the Eval Case write (the duplicate question, TI-I59) is the
  same on both.
- **Why**: a Gold that does not run fails every grading and points at the yardstick, not at the Semantic Layer — it
  can never tell what to fix.

<!-- generated: spec-links — do not edit -->
- **Code**: `GoldSqlRunCheck#requireRunnable` · `GoldSqlRunCheck#run` · `SuggestionApplyService#apply` · `SuggestionController#run`
- **Tests**: `AnEvalCaseRegistersOnlyIfItsGoldRunsTest`
<!-- /generated -->

#### SG-I16 · A signal is what users do in their own work, and recording it changes nothing
- **Applies to**: the signal ledger
- **Rule**: a signal is recorded when a user saves an answer's SQL as a query or uses it as a report dataset, as is
  or edited, keyed by the turn; never by asking anyone. Recording only appends: it closes, applies or creates
  nothing, and a failure to record never fails the user's save. A save with no turn behind it records nothing.
- **Why**: asking gathers no sample and burdens the user (SG-I7); a ledger that could move state would let use
  promote a yardstick without a person (SG-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `SavedSqlBindingService#save` · `SavedSqlService#save` · `SavedSqlService#update` · `SignalEventRecorder#record` · `SignalKind`
- **Tests**: `SavedSqlSourceTurnTest` · `SignalEventRecorderTest` · `SignalPolicyTest`
<!-- /generated -->

#### SG-I17 · Signals order new Eval Cases; they never decide, and signs are never netted
- **Applies to**: signals on the queue
- **Rule**: in the queue, signals apply only to new Eval Case Suggestions, as counts per kind. They order only among
  rows with the same target and people counts, never above them, and never in newest-first order. Positive and edited signals
  are shown and weighed separately, never netted. No signal makes a Suggestion apply, and no signal is not a
  signal: a row without one is not doubted.
- **Why**: a signal on an edit Suggestion belongs to that turn's answer, not to the definition to fix. Netting folds
  "used as is" into "had to edit", which says the answer was wrong. Most users leave no mark, so absence means
  nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `SignalPolicy` · `SuggestionItemDto` · `SuggestionReviewService#comparator` · `SuggestionReviewService#signalWeight`
- **Tests**: `SignalPolicyTest` · `SignalsOnlyBreakTiesAmongEvalCasesTest`
<!-- /generated -->

#### SG-I20 · No Suggestion duplicates a waiting one or an item on main, or adds what main's save refuses
- **When**: the answering agent, Prospector or an agent over MCP leaves a Suggestion
- **Evaluation**: first matching row, top to bottom

| # | Condition | suggest | refuse |
|---|---|---|---|
| 1 | it adds an item whose name is already on main | no | yes; the refusal says to suggest a change of that item |
| 2 | it adds an Expression or a Join whose expression the save check refuses on main | no | yes; the refusal carries the save check's reason |
| 3 | it adds an item **and** an Unjudged Suggestion adds one with the same name | no | yes |
| 4 | it changes or deletes **and** an Unjudged Suggestion has the same tool, target **and** arguments | no | yes |
| 5 | otherwise | yes | no |

- **Also**: an item's name is what it is called by: an Expression's or a Join's name, a Memory's or a Skill's name, a
  prompt's name with its description, an Eval Case's question. Two names are the same when the edit that adds the
  item would refuse the second because of the first (for an Eval Case, TI-I59), so the queue never holds a card whose
  apply its name refuses. The save check of row 2 is the one adding that Expression or Join runs — tables and columns
  on the Semantic Layer, its form, its calls — run against main without saving; a change, a Context or an Eval Case
  is not checked here. The source does not matter, and neither does the rest of an add's content: a second
  Eval Case for a question is refused whatever its Gold SQL. A different change on the same target is left and
  counts in the same-target order. Only Unjudged Suggestions are compared: a target a person Discarded may be raised
  again, from a new turn. A turn the answering agent already suggested on is still read, so Prospector adds what
  that agent missed.
- **Why**: two adds of one name are one decision, since only one of them can apply, and two cards make the judge
  decide it twice. The one that came first stays; if its content is wrong, a person Discards it and a later turn may
  raise it again. An add whose name is already on main cannot apply at all, nor can an add whose expression main's save
  check refuses — a card the judge can only Discard — and the refusal tells its author what to read and fix. A pure copy of a change only inflates
  the same-target count and gives the judge nothing new; a different change on the same target is evidence that the
  target matters.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSuggestionService#refuseDuplicate` · `NewItemIdentity`
- **Tests**: `NoSourceLeavesADuplicateSuggestionTest` · `NoSuggestionTheSaveWouldRefuseTest` · `SuggestionsLeftAtOnceLeaveOneCardTest`
<!-- /generated -->

#### SG-I24 · On quring, Prospector is a Product skill its trigger's owner runs, and it only leaves Suggestions
- **Applies to**: Prospector on quring, which reads quring-agent's finished turns
- **Rule**: it is the Product skill `Prospector`, run by a Conversation Trigger on finished turns in a normal
  conversation of the trigger's owner and as that owner (PTG-I2, PTG-A1); there is no deployment setting that turns it
  on. It reads a turn only through quring's turn read, as the owner may see it (PTG-C3): the owner's own turns,
  or, for a System Admin or a Universe Admin, the turns of that Universe (PTG-I3). It reads the Semantic Layer and
  context with the owner's read tools, under the owner's Access Rules, and its LLM is the owner's model
  on quring (LLM-I24). It leaves Suggestions of the kinds its trigger names (all three when none) only through
  the Suggest tools, or an edit tool called with `suggestOnly`, as any client calls them; it calls no write that
  applies. What it leaves passes the queue's checks as any Suggestion does (SG-I13, SG-I20), and applying stays a
  person's (SG-I1). Each turn fires its trigger once, and a turn a trigger started is never read (PTG-I5, PTG-I11).
- **Why**: quring's turns live in quring-agent, and reading them is work a person sets up for their own turns, not a
  feature a deployment switches on. Running as the trigger's owner bounds what it sees by what that person may see; the
  queue's checks, not who read the turn, keep a Suggestion the same and refuse copies of a waiting one.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/ProductSkills.java` · `quvi-agent/src/main/resources/skills/prospector.md`
- **Tests**: `AnEditSuggestedOverMcpReachesTheQueueTest`
<!-- /generated -->

#### SG-I25 · A disputed answer changes a shared definition only through its owners
- **Applies to**: an agent on quring whose person says an answer is wrong, where an Ask Order can be used (ASK-I11)
- **Evaluation**: first matching row, top to bottom, by what the agent finds

| # | Condition | answer again | suggest | ask the owners |
|---|---|---|---|---|
| 1 | the error is this question's alone, **or** the person counts in a way of their own | yes | no | no |
| 2 | no definition would mend it, **or** no Ask Order covers that kind of definition | no | no | no: a VOC is offered (VOC-C12) |
| 3 | the Ask Order takes `ReviewSuggestion` **and** the person may leave a Suggestion | no | yes | yes, as a decision on that Suggestion |
| 4 | otherwise | no | no | yes, as a question |

- **Also**: this is the Product skill `Disputed Answer`. The agent applies nothing itself, whatever its person's roles. The owner asked applies or discards on the card with their own rights (ASK-I12, SG-I11). Someone who may not judge is turned away by the server and the next is asked. Applying writes to a Branch, so the agent says that the definition is changed only once it is merged (SG-I1).
- **See**: SG-I7 · SG-C3 · ASK-I13 · VOC-C12 · MSF-C8
- **Why**: most disputes are about one question and need nobody else. A shared definition changes everyone's answers, so its owners decide, and a VOC that waits to be read in a list reaches them later than a card does.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpPersonDecision#cannotJudge` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/ProductSkills.java` · `quvi-agent/src/main/resources/skills/disputed_answer.md`
- **Tests**: `McpPersonDecisionTest`
<!-- /generated -->

## 4. Contracts

#### SG-C1 · Leaving a Suggestion
- **When**: the answering agent calls a Suggest tool with its pair's arguments, the reason and the user's words, or
  an agent calls `SuggestAddEvalCase` over MCP
- **If all**:
  - the call has the shape SG-I13 requires
- **Then**: suggest, returning the new Suggestion's number; nothing else changes
- **Otherwise**: refuse, returning why
- **Why**: a wrong shape is caught at once, not at apply (SG-I13).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSuggestionService` · `SuggestAddEvalCaseHandler`
- **Tests**: `SuggestionNeedsAPersonTest`
<!-- /generated -->

#### SG-C2 · Listing
- **Applies to**: the queue
- **Rule**: filter by state (default Unjudged), by kind, by action and by source, and by a word in the target,
  rationale or the user's words; order by most on the same target (default) or newest. The counts
  of kind × action come with the filter. Every Suggestion shows its source. The same queue can be read by Batch:
  one Batch's rows, the rows in no Batch, or a page of Batch heads (each carries its count, its actions and its
  span). Pages of heads are cut by Batch, never by row, and every count is taken under the same conditions as the
  list.
  Target and people counts are computed then among Unjudged Suggestions, never written onto one; in the default
  order, signals break ties among new Eval Cases (SG-I17). Filtering narrows the set; ordering never changes it.
  The agent reads all of it with `ListSuggestions`: the rows, each with its call (tool and arguments) and its grounds, the Batch heads, the counts, and one Suggestion by id
  whatever its state. It reads the Universe the person stands in and is open to the people who read the queue (SG-I11).
- **Why**: the counts are a sort key, not grounds to apply (SG-I1). Kind, action and source narrow one queue rather than make separate ones (SG-A1). The same-target count ignores source: two writers on one target is more evidence, not
  less.

<!-- generated: spec-links — do not edit -->
- **Code**: `Suggestion#kind` · `SuggestionItemDto` · `SuggestionReviewService#batches` · `SuggestionReviewService#comparator` · `SuggestionReviewService#list`
- **Tests**: `ASessionsSuggestionsFormOneBatchTest` · `ListSuggestionsOffsetWindowTest` · `ListSuggestionsViewsTest` · `SignalsOnlyBreakTiesAmongEvalCasesTest` · `SuggestionNeedsAPersonTest` · `TheQueueIsFilteredByKindAndActionTest`
<!-- /generated -->

#### SG-C3 · Raising a judgment card
- **When**: the agent is asked to judge one Suggestion
- **If all**:
  - the Suggestion is Unjudged
- **Then**: raise its card: the target's current value → new value, the reason and the user's words. Arguments refined
  with the operator, when passed, are what the card shows and what runs.
  A discard reason the agent passes is proposed on the card, and the person may change or clear it before discarding
- **Otherwise**: no card is raised
- **Why**: what is judged is what runs (SG-I14), and a Suggestion is judged once (SG-I12). The card comes out of a
  conversation, so the reason for discarding is usually in it already; the person should not retype it.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReviewSuggestionHandler` · `SuggestAddEvalCaseHandler`
- **Tests**: `AnEvalCaseSuggestionOverMcpIsAppliedOnThePersonsConfirmTest`
<!-- /generated -->

## 5. Intended asymmetries

#### SG-A1 · The Suggestions screen is one queue
- **Applies to**: where the Suggestion queue is shown
- **Rule**: the screen is named Suggestions and shows only this queue. Eval Case and edit Suggestions share it
  although only Eval Cases are a yardstick.
- **Why**: both are a person judging what a conversation left and moving it into an asset by the same judgment
  (SG-I14). Gold Candidates, which once shared the screen, are retired (ADR r7gq4m).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SG-A2 · Gold from conversation enters only as a Suggestion, its SQL possibly an agent's
- **Applies to**: new Eval Cases from conversation
- **Rule**: no background judge decides what is Gold. Prospector reads finished turns, but it drafts: a new Eval
  Case is a question and Gold SQL the answering agent, Prospector or the agent wrote, and it
  registers only when a person applies it and its Gold runs (SG-I15).
- **Why**: candidates mined from every turn grew faster than people could judge, and a signal on a near-Gold SQL did
  not tell which was Gold. Machine checks stop at "it runs"; correctness stays a person's (ADR r7gq4m). A drafter is
  not a judge: what Prospector leaves waits for a card like anything else (ADR pve2l8).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSuggestionService#suggestEvalCase` · `GoldSqlRunCheck#requireRunnable` · `SuggestionApplyService#apply`
- **Tests**: none
<!-- /generated -->

#### SG-A3 · Applied means "written on the Branch", not "in operation"
- **Applies to**: an Applied Suggestion whose Branch closes without merge
- **Rule**: the edit is discarded with the Branch, but the Suggestion stays Applied.
- **Why**: judging is once (SG-I12); reaching operation is Pull Request and merge (SG-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: `SuggestionApplyService#apply` · `SuggestionReviewService#resolve` · `SuggestionStore`
- **Tests**: none
<!-- /generated -->

#### SG-A4 · A Suggestion list lives in the long-text store and is rewritten whole, in one line
- **Applies to**: Suggestion storage
- **Rule**: each turn's Suggestion list is one long-text record, and which turns of a Universe hold a list is a table
  of its own that the queue reads. A list is rewritten whole on every write, so every write to a Suggestion list —
  leaving a Suggestion and judging one alike — waits its turn in one queue-wide line and re-reads the list once its
  turn comes; no write overwrites another. Editing a target and the run check while applying stay outside the line.
- **See**: DL-I20 (a list grows without bound; which turns hold a list belongs to no one row: an MCP session's list has
  no turn row, and a list outlives its turn's records under retention, TR-C5)
- **Why**: a list has many writers — the answering agent, Prospector, an MCP session across all its calls, and every
  judgment — and a whole-list rewrite left unserialized returns other Suggestions' judgments to Unjudged (SG-I12).
  One line for the whole queue is simpler than one per list, and its writes are short.

<!-- generated: spec-links — do not edit -->
- **Code**: `SuggestionStore#append` · `SuggestionStore#replace` · `SuggestionTurn` · `TextStoreEntityType` · `TextStoreService#write`
- **Tests**: `AnUnreadableListIsNotOverwrittenTest`
<!-- /generated -->

#### SG-A6 · Judging several at once is for Eval Cases only
- **Applies to**: applying or dismissing Suggestions picked on the Suggestions screen
- **Rule**: only Eval Case Suggestions (new, changed or deleted) can be picked; each goes the same path as one judged
  alone. Applied, one whose Gold SQL does not run, or whose case is gone, stays Unjudged with the reason shown.
  Dismissed, one optional reason is asked once and kept on each (SG-I12), and one judged meanwhile is counted as not dismissed.
  Semantic Layer and context edits are judged one at a time.
- **Why**: an edit tool may ask to confirm what else changes, and that differs per edit; an Eval Case has no such step,
  and a reviewed batch of them is the case the screen exists for (ADR dgdkku). Cases are found by question, so the order
  of a batch does not change what it does. Background reading leaves Eval Cases far faster than they are worth
  registering, so the ones a person rejects must leave the queue the way the ones they accept do.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SG-A9 · A Batch is a view, not a unit of judgment
- **Applies to**: the Batch view of the Suggestions screen
- **Rule**: a Batch is formed by the list from one MCP session's Suggestions, whatever their state, so judging some of
  them leaves the rest in the same Batch. Applying a Batch reads the Batch's Unjudged Eval Cases from the server and
  sends each the way one applied alone (SG-A6); dismissing a Batch takes one optional reason and puts it on each
  Suggestion (SG-I12). A Suggestion that cannot be applied stays Unjudged with the reason counted in the result. A Batch has no
  state of its own and is never closed.
- **Why**: a Batch is how an outside agent's one job arrives, so the operator must be able to read and judge it
  together; but each Suggestion still rests on its own Gold SQL and its own case, so nothing is judged by belonging.
  Storing a Batch would make a second state to keep in step with the Suggestions it only names.

<!-- generated: spec-links — do not edit -->
- **Code**: `SuggestionReviewService#batches` · `SuggestionReviewService#list`
- **Tests**: `ASessionsSuggestionsFormOneBatchTest`
<!-- /generated -->

#### SG-A10 · The agent never writes Eval Cases: it proposes, and a person applies
- **Applies to**: creating, editing and deleting Eval Cases through the operator tools
- **Rule**: the Eval Case suggest tools (add, edit, delete) write nothing. Their fields are the Eval Case's own: question,
  Gold SQL, alternative Gold, follow-up turns, result comparison, performance limits, description, per-tool caps (named as
  in Eval's import format). A change can also put a result-comparison field or a performance limit back to
  following the global setting — per case, the fields Eval's scoring-settings reset clears (TI-I61); a field cannot
  take a value and go back in one change. A deletion names one case or several. The MCP surface has no screen to draw
  a card: a new case, an edit and a deletion all wait in the Suggestion queue for a person to apply, each case of a
  deletion as its own Suggestion; a queued edit or deletion finds its case again by the question it was
  left with. Where the client can ask and the person can apply, the MCP surface puts the card to the person through the
  client instead (current value → new value, reason), and only their accepted answer registers, partially changes or
  deletes the case as that person, finding the case by its question (MSF-C11). Applying re-reads the current value at
  that moment and writes only the fields that still change; it asks again only when a field's current value moved since
  the card was raised, showing that value → the new one. A card holds the case by internal identifier, not number, since
  deletion renumbers. This is not a blocking exchange: the call returns at once, and the owner of the write is a person.
  Applying writes to a Branch like any other Eval Case write and is rejected on main (TI-I14); the case is found in the
  Version the conversation stands on.
- **Why**: if the agent could write, a path would open to fix the criteria instead of the Semantic Layer (ADR t6pc3m, ADR
  y4hd9k, ADR zzypv8; when t6pc3m was decided Eval Cases were outside the Version, and now they ride the Version axis, ADR
  c4tq8w).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#requireWritableCase` · `SuggestAddEvalCaseHandler` · `SuggestEditEvalCaseHandler`
- **Tests**: `ASuggestedEditPutsScoringBackToTheGlobalSettingTest` · `AnEvalCaseSuggestionOverMcpIsAppliedOnThePersonsConfirmTest` · `EvalCaseChangeIsSuggestedNotWrittenTest` · `SeveralEvalCasesAreSuggestedForDeletionInOneCallTest`
<!-- /generated -->

## 6. Out of scope

- **Suggesting personal custom context to the user** (SG-I6).
- **Moving into documents.** The only entry for permanent prose is a Document Query an operator registered
  (DOC-I1).
- **Grouping Suggestions by similar wording.** Only the same target counts; no machine decides whether two
  sentences mean the same.
- **Retiring or updating applied edits automatically.** Once on a Branch, an edit is part of the Semantic Layer or
  custom context, and later fixes and reverts follow those rules.
- **External agents (MCP) closing the queue.** Judging happens in the operations console, on the screen or in a
  conversation.

## Appendix

### Open questions

- Should an Applied Suggestion reflect whether its edit was merged or discarded with its Branch?
- What measures whether applied edits actually changed answers?
