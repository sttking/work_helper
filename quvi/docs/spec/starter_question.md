# Starter Question — Business Intent

> ID prefix: SQ
> Related: `universe.md` · `suggestion.md`·`eval_infrastructure.md` (making, registering Gold) ·
>   `chat_workspace.md` (the screen) · `conversation.md` (the sent question's record, chat turns) · `auth_and_roles.md` ·
>   `report.md` (the relative date catalog) · `agent.md` ·
>   `mcp_server_forward.md` (the data surface) · `quvi_app.md` (an app's `starters`) ·
>   ADR [x7hqwt](../adr/x7hqwt-starter-questions-draw-from-this-deployments-own-chat-turns.md) ·
>   ADR [yc96gh](../adr/yc96gh-a-person-approves-every-drawn-utterance-on-a-fresh-answer-and-every-decision-is-kept.md)

## 1. Purpose / Why

A person facing an empty conversation screen **does not know what they can ask.** The operator who built the
Universe knows what its data answers; the person typing the first question does not, so one unanswered try
becomes the product's first impression. Here **a few sentences
confirmed to get an answer are offered on the empty conversation screen, turning the first question into a choice.**
The person responsible for the Universe picks them; the product offers none of its own.

A fixed list goes stale, and few people have the time to keep writing new sentences. So a Universe can also draw
**sentences its own people typed and got answered**, with their dates moved to today. The product finds
and re-dates such sentences and never writes one. **A person decides which of them are offered**, looking at the answer a
fresh run gives and not only at the question: a good question that answers badly is no good first question. Every
decision is kept with its reasons and with what the person was shown, so how people decide is recorded.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| shown | Offered on the empty conversation screen. |
| taken down | Not shown; its text is kept. |
| backed | A Gold case with the **same utterance** is in the same Universe's active main. |
| not backed | No such Gold case. |
| unchecked | Look up failed; backing is unknown. |
| simple | A chat turn whose answer rests on exactly one successful data question. |
| compound | A chat turn that asked two or more successful data questions. |
| candidate | A sentence a harvest chose and verified and left for a person to decide. |
| awaiting | A candidate no person has decided yet. |
| approved | A candidate a person let through; only approved candidates are drawn. |
| rejected | A candidate a person turned down, with reasons; it is not put again. |

### Actions

| Action | Meaning |
|---|---|
| send | Submit a sentence as the person's question. |
| offer | Give quring's empty conversation its Starter Questions from the sources SQ-C13 names (SQ-I44, SQ-I45). |
| fill | Give the chosen Starter Question to the person to edit and stop; the person sends it, after changing it or not. |
| list | Return a Universe's shown Starter Questions in order. |
| add | Create a Starter Question. |
| edit | Change its wording. |
| move | Change its place in the order. |
| take down | Stop showing it; its text stays. |
| put up | Show a taken-down one again. |
| delete | Remove it with its text. |
| look up | Find the Gold case by a Starter Question's utterance, not by a stored reference. |
| import | Copy a Gold case's utterance into a Starter Question draft: a string, not a reference. |
| draw | On each read, pick at random from a draw source, in addition to the shown Starter Questions. |
| harvest | On a schedule, take the judged sentences of a Universe's recent chat turns through the rest of the gates, verify them and leave candidates for a person. |
| sort | Tell a candidate chat turn simple or compound. |
| re-date | Replace a sentence's date phrase with wording relative to today. |
| rewrite | Turn a follow-up into a standalone sentence from the earlier turns of its session (SQ-I39). |
| judge | The harvest's Product skill rates how worth asking a chat turn's sentence is (SQ-I35). |
| check duplicates | Compare a chosen sentence by meaning with the pool (SQ-I36). |
| verify | Answer a sentence once from data, as the harvest's Operator, and keep what answered it for the person who decides (SQ-I28). |
| review | A person looks at an awaiting candidate with its evidence (SQ-I33). |
| approve | Let a candidate through to be drawn. |
| reject | Turn a candidate down, with reasons. |
| reconsider | Put an approved or rejected candidate back to awaiting. |
| mark | Show a Starter Question's backing state on the authoring screen. |
| warn | Tell the operator on the authoring screen. |
| refuse | Reject an authoring request. |

- **Starter Question**: a sentence offered on the empty conversation screen as a first question.
  **Handed to the person, it is a query that runs, not a hint**: sent unchanged, it is asked as is.
- **Gold case**: a question with Gold SQL registered. This domain neither makes nor owns it.
- **Draw source**: where drawn sentences come from — Gold cases (Gold draw, SQ-I17) or approved candidates (utterance
  draw, SQ-I20), the latter split into simple and compound.
- **Follow-up**: a chat turn whose sentence leans on earlier turns of its session ("and last month?").
- **Author**: the person who typed the sentence a candidate carries. The **askers** are the distinct people who asked
  the same of it (SQ-I24).
- **Pool**: every pinned Starter Question, every Gold case's utterance on the active main and every candidate in any
  state. What the
  duplicate check compares against (SQ-I36).
- **Gate**: a check a chosen sentence passes before a person sees it: judge, then check duplicates, then verify
  (SQ-I37).
- **Harvest window**: the days and hours in which a scheduled harvest may start (SQ-I38).
- **Ledger**: what the harvest keeps about every sentence that reached the gates: where it stopped, the judgement it
  carried and what people said of that (SQ-I42, SQ-I43).
- **Excluded user**: a person whose chat turns harvest does not read, such as a tester (SQ-I41).
- **Review check**: one of the fixed questions a person answers about a candidate (SQ-I34): it reads alone; it names no
  one; it is worth asking; its answer is right and useful; its answer is worth waiting for; it fits this business; it
  is timely today.
- **Chat turn**: one sentence a person typed to the agent on the chat screen, with what it did to answer.
- **Data question**: a question the agent puts to the data within a chat turn: a result table or a SQL that ran. Its
  wording is the agent's, not the person's.
- **Query shape**: a data question's SQL with every literal replaced by a placeholder; two SQL that differ only in
  values have the same shape.
- **Asker**: the person who typed a chat turn. Counted by person, not by turn.

## 3. Invariants

#### SQ-I1 · A Starter Question belongs to one Universe
- **Applies to**: every Starter Question
- **Rule**: it is bound to one Universe.
- **Why**: a Universe's sources set what is worth asking; one set per deployment would offer people questions
  their data cannot answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestion#universeId` · `StarterQuestionService#listForCaller` · `quvi-data/src/main/resources/db/changelog/v2.11.5/001-create-starter-question.xml`
- **Tests**: `McpStarterQuestionToolTest` · `UniverseAxisWriterCoverageTest`
<!-- /generated -->

#### SQ-I2 · A Starter Question the person sends is indistinguishable from a typed question
- **Applies to**: a Starter Question chosen and then sent
- **Rule**: it is sent on the same path and kept in the same conversation record as a typed question. Choosing it
  does not send it.
- **Why**: another path would give that turn its own tracking, reproduction and evaluation rules, on the first
  question, where they must be whole.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-I3 · Reading the list never fails
- **Applies to**: reading the Starter Question list
- **Evaluation**: first matching row, top to bottom

| # | Condition | list |
|---|---|---|
| 1 | the caller has no Universe | empty, not an error |
| 2 | the list cannot be read | empty, not an error |
| 3 | the draw cannot be read | the shown Starter Questions only, with no redraw |
| 4 | otherwise | the shown Starter Questions and the drawn ones (SQ-C1) |

- **Why**: the list decorates the screen; blocking the conversation for it loses more. New accounts lack a Universe.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionChatViewService#forCaller` · `StarterQuestionService#listForCaller`
- **Tests**: `McpStarterQuestionToolTest` · `StarterQuestionGoldDrawTest` · `StarterQuestionScopeTest` · `StarterUtteranceDrawTest`
<!-- /generated -->

#### SQ-I4 · Authoring needs the Semantic Layer Editor role and works only in one's own Universe
- **When**: a request to add, edit, move, take down, put up or delete, to set the draw, to harvest, or to review
- **If any**:
  - the caller does not hold the Semantic Layer Editor role
  - the Starter Question's Universe is not the caller's own (Universe decides, not role)
- **Then**: refuse
- **Otherwise**: carry out the request
- **Why**: only someone who knows a Universe's data knows whether a sentence gets an answer, and those who edit its
  definitions are the ones who do. Starter Questions are not versioned, so the role is the whole gate: no Branch and no
  approver or maintainer. Adding a pinned sentence is the direct path, with no gates and no review, and needs the
  same role as reviewing a candidate.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionAuthoringController` · `StarterQuestionService#requireOwned` · `UniverseScopeGuard#requireUniverse`
- **Tests**: `SecurityMatcherOrderTest` · `StarterQuestionScopeTest` · `StarterQuestionsSettingAreaTest`
<!-- /generated -->

#### SQ-I5 · The product seeds no Starter Question
- **Applies to**: every Universe's list
- **Rule**: empty by default; the person responsible for the Universe fills it.
- **See**: CTX-I5 (the same line for custom context)
- **Why**: operators would see sentences they did not write, with no guarantee they reach that deployment's data.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionService#add` · `quvi-data/src/main/resources/db/changelog/v2.11.5/001-create-starter-question.xml`
- **Tests**: none
<!-- /generated -->

#### SQ-I6 · One Starter Question per wording in a Universe
- **Applies to**: one Universe's Starter Questions, taken-down ones included
- **Rule**: at most one has a given wording.
- **Why**: the same sentence offered twice is a defect; exempting taken-down ones lets a forgotten one be recreated and
  shown twice once put up.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionService#add` · `StarterQuestionService#edit` · `StarterQuestionService#requireNoDuplicate`
- **Tests**: `StarterQuestionScopeTest`
<!-- /generated -->

#### SQ-I7 · A Universe's count and each one's length are capped
- **Applies to**: one Universe's Starter Questions
- **Rule**: the count is capped, **counting taken-down ones** (as SQ-I6); each one's length is capped.
- **Why**: the cap keeps the first question a choice; more turns choosing into reading. Uncounted taken-down
  ones could exceed it when put up, so a Universe at the cap must delete before it adds.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestion#MAX_LENGTH` · `StarterQuestion#MAX_PER_UNIVERSE` · `StarterQuestionRepository#countByUniverseId` · `StarterQuestionService#normalize`
- **Tests**: `StarterQuestionScopeTest`
<!-- /generated -->

#### SQ-I8 · Take down and delete are different actions
- **Applies to**: removing a Starter Question from the screen
- **Rule**: take down keeps the text.
- **Why**: seasonal and event ones are taken down and put up again.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestion#setActive` · `StarterQuestionService#delete` · `StarterQuestionService#setActive`
- **Tests**: none
<!-- /generated -->

#### SQ-I9 · The operator sets the order, and an unordered list is stable
- **Applies to**: a Universe's list order
- **Rule**: the operator sets it; a list never ordered still comes in the same order on every read.
- **Why**: if it shifts between reads, people cannot follow what they changed.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionRepository#findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc` · `StarterQuestionService#add` · `StarterQuestionService#moveDown` · `StarterQuestionService#moveUp`
- **Tests**: `StarterQuestionScopeTest`
<!-- /generated -->

#### SQ-I10 · Dissolving a Universe removes its Starter Questions
- **When**: a Universe is dissolved
- **Rule**: its Starter Questions and its draw slot count go with it.
- **Why**: one left is an orphan that no read finds and nobody sees.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionRepository#deleteByUniverseId` · `UniverseConfigTeardown#deletions`
- **Tests**: none
<!-- /generated -->

### Gold backing

#### SQ-I11 · The link to a Gold case is not stored
- **Applies to**: backing
- **Rule**: the same utterance in the same Universe's active main is the link.
- **Why**: a Version has one Gold per utterance, so the utterance is the key. A stored reference turns false
  silently when the Gold is deleted or reworded, and still shows "verified".

<!-- generated: spec-links — do not edit -->
- **Code**: `GoldEvalCaseLookupService#byQuestion` · `StarterQuestion` · `StarterQuestionAuthoringViewService#board`
- **Tests**: `GoldTestLookupByWordingTest`
<!-- /generated -->

#### SQ-I12 · Backing matches by Gold registration's duplicate rule
- **Applies to**: deciding backing
- **Rule**: the match is the rule Gold registration uses to refuse a duplicate.
- **See**: TI-I59
- **Why**: if only one side normalized wording, a sentence shown backed would silently register as a new case.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCrudService#canonicalQuestion` · `GoldEvalCaseLookupService#byQuestion` · `StarterQuestionService#normalize`
- **Tests**: `GoldTestLookupByWordingTest`
<!-- /generated -->

#### SQ-I13 · A backed Starter Question's wording is edited only through its Gold case
- **When**: an operator edits a Starter Question's wording on the authoring screen
- **If all**:
  - it is backed
- **Then**: refuse; it changes only with its Gold case (SQ-I16)
- **Otherwise**: edit
- **Why**: a backed sentence is its Gold case's utterance; two editors would split them.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionService#edit`
- **Tests**: `StarterQuestionGoldBackedEditTest` · `StarterQuestionsSettingAreaTest`
<!-- /generated -->

#### SQ-I14 · Missing or failing backing never takes a Starter Question down by itself
- **Applies to**: a shown Starter Question
- **If any**:
  - it is not backed
  - its Gold failed on the last run
- **Then**: warn; only a person may take it down (except SQ-I16 row 1)
- **Otherwise**: nothing happens
- **Why**: a silently shrinking list is unobserved; an operator cannot ask why one they never took down is gone.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionAuthoringController#hide` · `StarterQuestionService#setActive`
- **Tests**: none
<!-- /generated -->

#### SQ-I15 · Authoring never makes Gold
- **Applies to**: the Starter Question authoring screen
- **Rule**: the direction is one way, Gold to Starter Question.
- **See**: SG-I1, SG-I15
- **Why**: Gold comes only through a person judging a Suggestion from a conversation; a sentence planted from this
  screen pollutes the answer distribution, seen only late in evaluation results.

<!-- generated: spec-links — do not edit -->
- **Code**: `GoldEvalCaseLookupService` · `StarterQuestionAuthoringController` · `StarterQuestionAuthoringViewService`
- **Tests**: none
<!-- /generated -->

#### SQ-I16 · A backed Starter Question follows its Gold case's merges into main
- **When**: a merge changes the Gold cases on a Universe's active main
- **Evaluation**: first matching row, top to bottom

| # | Condition | edit | delete |
|---|---|---|---|
| 1 | it deletes a Gold case that backed a Starter Question, or rewords it to a text none may have (SQ-I6, SQ-I7) | no | yes |
| 2 | it rewords such a Gold case | yes: to the new utterance | no |
| 3 | otherwise | no | no: added Gold adds nothing; only a person imports (SQ-C4) |

- **Why**: edits belong to the Gold case (SQ-I13); only main moves them, as a Branch is unfinished. Gold is often
  added for a task, not for the screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `GoldEvalCaseLookupService#questionsByCaseKey` · `StarterQuestionGoldFollower#onMainVersionCommitted` · `StarterQuestionGoldFollower#plan` · `StarterQuestionService#applyGoldFollow`
- **Tests**: `StarterQuestionGoldFollowerTest`
<!-- /generated -->

### Drawn Gold

#### SQ-I17 · Gold is drawn only when the Universe turns it on
- **Applies to**: a Universe's empty-screen list
- **Rule**: the Universe sets a slot count, from 0 to a cap; none set is 0. Drawn ones are offered in addition to the
  shown Starter Questions, which keep the operator's order.
- **See**: SQ-I5
- **Why**: a drawn question is still a sentence put in front of people, so the person responsible turns it on. A
  drawn one never displaces or reorders what the operator chose.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestion#MAX_GOLD_DRAW` · `StarterQuestionChatViewService#forCaller` · `StarterQuestionService#goldDrawOf` · `TextStoreEntityType`
- **Tests**: `StarterQuestionGoldDrawTest`
<!-- /generated -->

#### SQ-I18 · Only Gold that passed its last run, left in the draw, worded unlike every Starter Question, is drawn
- **Applies to**: deciding draw candidates
- **If any**:
  - its last run did not pass, or has no judgment
  - the operator took that Gold case out of the draw, as it stands on the same Universe's active main
  - its utterance, trimmed, is a Starter Question of the same Universe, taken-down ones included
- **Then**: draw skips it
- **Otherwise**: draw may pick it
- **Why**: a pass is the only evidence the sentence gets an answer, not that it belongs in front of people; a
  customer may not want a question shown that still must be tested, so leaving the draw is a setting of the Gold
  case, not its deletion. A Gold case is in the draw unless taken out, so the slot count alone still turns the draw
  on (SQ-I17). A taken-down sentence coming back by draw undoes the take-down; a shown one would be offered twice (SQ-I6).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCrudService#starterDrawOff` · `GoldEvalCaseLookupService#drawCandidates` · `StarterQuestionAuthoringViewService#board` · `StarterQuestionChatViewService#forCaller`
- **Tests**: `GoldTestLookupByWordingTest` · `StarterQuestionGoldDrawTest`
<!-- /generated -->

#### SQ-I19 · Every read draws anew, once per empty conversation
- **Applies to**: reading the list
- **Rule**: each read draws again from the candidates. The answer says whether candidates outnumber slots. A person
  gets a new draw with the next empty conversation, never on demand.
- **Why**: the questions are meant to vary. A redraw on demand can bring back the same sentences and look broken, so
  none is offered.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionChatDto` · `StarterQuestionChatViewService#forCaller`
- **Tests**: `StarterQuestionGoldDrawTest`
<!-- /generated -->

### Drawn utterances

#### SQ-I20 · Utterance draw is offered only when the Universe turns it on, in its own slots
- **Applies to**: a Universe's empty-screen list
- **Rule**: the Universe sets a slot count for simple and one for compound, each from 0 to a cap; none set is 0.
  Drawn ones are approved candidates (SQ-I32), offered in addition to the shown Starter Questions. The operator who
  last saved a count above 0 is the harvest's Operator (SQ-I28).
- **See**: SQ-I5, SQ-I17
- **Why**: a drawn sentence is put in front of people, so the person responsible turns it on and a person approves
  each sentence (SQ-A6). Its source is what this deployment's own people asked and got answered, so SQ-I5's concern,
  sentences that may not reach this deployment's data, does not hold. Compound questions show what exploration
  answers but take longest, so their count is set apart.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionChatViewService#forCaller` · `StarterQuestionService#saveUtteranceDraw` · `UtteranceDrawStore#slotsOf`
- **Tests**: `StarterUtteranceDrawTest`
<!-- /generated -->

#### SQ-I21 · A candidate is the sentence a person typed, never the question the agent put to the data
- **Applies to**: harvesting
- **Rule**: candidates come only from chat turns, as the person typed them, or, for a follow-up, as its standalone
  rewrite (SQ-I39). A data question's wording, an Eval Case's question and a turn that is not a person's chat turn are
  not candidates. A Universe with no chat turn has no candidates.
- **Why**: the empty screen offers what a person would type. A data question is the agent's rewrite and an Eval
  Case's question is the data agent's input; offered to a person, either reads like a request to a machine. Taking a
  turn no person typed would bring that back.

<!-- generated: spec-links — do not edit -->
- **Code**: `SessionService#unlistedAmong`
- **Tests**: none
<!-- /generated -->

#### SQ-I22 · Which chat turns can become a candidate
- **Applies to**: harvesting, for each chat turn in the window (SQ-I29)
- **If any**:
  - it did not end normally
  - it asked no successful data question
  - a data question it rests on returned no rows: the one, for simple; every one, for compound
  - it was retracted by a question edit
  - its sentence is longer than 500 characters
  - it has a VOC, or its SQL was kept as a query or a report dataset only after an edit
  - its sentence, trimmed, is a Starter Question of the same Universe (taken-down ones included) or a Gold case's
    utterance on its active main
  - its sentence, re-dated, is already a candidate of the same Universe, in any state (SQ-I30)
- **Then**: harvest skips it
- **Otherwise**: harvest may take it
- **Why**: an error, an empty answer, a withdrawn question or one its asker had to correct is no evidence the sentence
  gets an answer. A Starter Question or Gold case is already offered by its own path (SQ-I6, SQ-I18).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-I23 · Simple and compound are told apart by successful data questions, not by tables or tries
- **Applies to**: sorting a candidate chat turn
- **Evaluation**: first matching row, top to bottom

| # | Condition | sort |
|---|---|---|
| 1 | exactly one successful data question | simple |
| 2 | two or more successful data questions | compound |
| 3 | otherwise | none (SQ-I22 skips it) |

- **Why**: a question that needed exploration is the one that shows what the product does, but its SQL says nothing
  about what was asked: its first, exploratory query is often a simple question's whole query. Counting failed tries
  would make a question compound because the agent stumbled.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-I24 · A simple question goes on to the gates when distinct askers asked the same query shape, or when it is judged high
- **Applies to**: simple chat turns
- **Rule**: turns whose one data question has the same query shape are one group. A group goes on to the gates
  (SQ-I37) if at least two distinct askers are in it, or if its sentence reaches the high bar of the judgement
  (SQ-I35). Its sentence is one of the group's, chosen by SQ-I26.
- **Why**: two people rarely type the same words, so wording cannot group; the shape of the SQL that answered can, the
  same way every time, and it also groups the same question asked about another month. Several askers say a question is
  common, which is worth showing though it may be plain. Few askers do not say it is poor: a question that tests an
  idea may be asked by one person, so a high judgement lets it through. The group is undercounted when the agent
  writes different SQL for the same question, which leaves fewer sentences, never a wrong one.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-I25 · Compound questions are grouped by what they set out to find, and need no count of askers
- **Applies to**: compound chat turns
- **Rule**: compound sentences that set out to find the same thing are one group, told by the comparison of SQ-I36;
  their SQL is not compared. A group needs no minimum of askers; it goes on to the gates (SQ-I37) on its judgement
  alone.
- **Why**: exploration differs on every run, so SQL cannot group compound questions (SQ-I23); only their meaning can.
  Their askers are few, and the questions worth most are often asked once, so the judgement and the run stand in for
  the count.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-I26 · The sentence must read alone and name no one
- **Applies to**: choosing a group's sentence
- **If any**:
  - it reads only after an earlier turn of its conversation
  - it names a person, or a value that identifies one (an account, a customer number and the like)
- **Then**: harvest does not choose that sentence; a group with no other sentence yields no candidate
- **Otherwise**: it may be chosen; among several, the shortest one that re-dates (SQ-I27)
- **Also**: whatever judges this sees sentences, data questions and query shapes, never result rows.
- **Also**: a follow-up that leans on earlier turns is not chosen as typed; it is rewritten instead (SQ-I39).
- **Why**: "and last month?" means nothing on an empty screen. A drawn sentence is shown to everyone in the Universe,
  while the person who typed it asked only for themselves. A question scoped to the asker ("my branch") stays: sent,
  it answers for whoever sends it (SQ-I2). Result rows are customer data and choosing a sentence does not need them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/prompts/starter_harvest.system.prompt`
- **Tests**: none
<!-- /generated -->

#### SQ-I27 · A date phrase is moved relative to today, counted from when the turn was asked
- **Applies to**: each date phrase in a chosen sentence
- **Evaluation**: first matching row, top to bottom

| # | Condition | re-date |
|---|---|---|
| 1 | it names an unchanging anchor (a founding date and the like), not a period meant to move | no: kept as is |
| 2 | counted from the day the turn was asked, it is one entry of the relative date catalog | yes: that entry's wording |
| 3 | otherwise | the sentence is not a candidate |

- **Also**: only date phrases change; no other word of the sentence does. The distance from the turn's day is
  counted, not judged.
- **See**: CR-C39 (the catalog)
- **Why**: the history ages, and a sentence about a month long past asks nothing worth asking today. A guessed
  distance silently asks another period. A phrase the catalog cannot say ("March 15th" → "the 15th of last month")
  would be a new sentence, which the product never writes. Relative wording is resolved when it is asked, like any
  typed question.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-I28 · A chosen sentence is verified before it is put to a person, and its answer is kept
- **Applies to**: a chosen sentence
- **Rule**: it is answered once from data, as the harvest's Operator (SQ-I20), on the active main of the Semantic
  Layer, before any person sees it. It becomes a candidate only if that answer is one SELECT that runs without error
  and returns rows. The SELECT and the names, columns and row counts of at most three tables it reads, never their rows,
  are kept with the candidate with the time it ran (SQ-I33). A sentence verified before is
  `decide: run anew / reused if recent enough`. The runs of one harvest are limited; a sentence beyond the limit
  waits for the next harvest. If that Operator no longer stands in the Universe or no longer holds the operator
  role, no one else verifies in their place: the harvest fails and nothing changes (SQ-I29). The verifying turn is
  not in the Operator's conversation list and is never a candidate itself.
- **Also**: where the harvest runs on quring (SQ-A8), the Product skill `Starter Harvest` verifies in the
  conversation its trigger opened for the harvest Operator, its owner (PTG-I2): it answers the sentence once itself as that
  Operator, with the Operator's model, reading the Semantic Layer and running SQL with the general data tools. An
  answer that needs to ask a person something, stops or fails does not pass. It passes on the SQL runs the judgement
  counts, at least one of them with rows. The answer kept is the one the Operator was shown, with the tables it rests on and no rows of them, and it
  goes to the person who decides with the sentence and the SELECT it rests on: each sentence goes up on a card, and is
  kept as an awaiting candidate with that run once the harvest Operator applies it, never as a pinned Starter
  Question. As in the data service, a verified sentence is run anew each harvest.
- **Why**: the person who decides must see that the sentence answers well now, not only that it is a good question.
  A re-dated sentence is another sentence, so its turn's answer is no evidence for it, and a compound question explores
  anew each time; so every candidate gets its own run. No person asked for this run, so it goes out as the Operator
  someone chose, never as the person who typed the sentence (SX-I9): that person did not ask for it, and the run would
  stand in their name. The one who turned the draw on chose to have it run. Rows reachable differ by person, so a
  sentence that answers for the Operator may answer with fewer rows for whoever sends it; sent, it runs as that
  person (SQ-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/resources/skills/starter_harvest.md`
- **Tests**: `VerifiedSentenceBecomesAnAwaitingCandidateTest`
<!-- /generated -->

#### SQ-I29 · Each harvest adds candidates from a recent window; a failed harvest changes nothing
- **Applies to**: a Universe with any utterance slot above 0
- **Rule**: a scheduled harvest, which the data service does not run on its own (DEP-D22), reads the chat turns of the last 90 days. A harvest that completes
  adds the
  candidates it chose as awaiting, withdraws an awaiting candidate that no longer qualifies, and never touches a
  decided one. A reconsidered candidate is awaiting but carries decisions, so it is not withdrawn (SQ-I34). The awaiting candidates are capped at 20 as a safety limit, since the gates (SQ-I37) already keep the queue small; a
  harvest adds the highest judged first and leaves the rest for a later one. A harvest that fails leaves everything as it
  was.
- **Why**: with a person deciding, a long queue is a queue nobody reads; the gates keep it short, and the limit
  guards against the day they do not. What nobody asks any more must not wait
  forever, so it is withdrawn. A shorter window leaves small deployments too few askers to reach SQ-I24, which is why
  who asked is kept across harvests. Emptying the
  list because one harvest failed would turn a passing fault into a blank screen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-I30 · A person decides each candidate, and the decision lasts
- **Applies to**: an awaiting, approved or rejected candidate
- **Rule**: an operator approves or rejects a candidate, in their own Universe only (SQ-I4). A decided candidate stays
  decided across harvests and is never put again until an operator reconsiders it. A candidate decided in the
  meantime by someone else is not decided twice: the later decision is refused and says so.
- **Why**: a wrong sentence needs a way off the screen that the next harvest does not undo, and a rejected one must not
  come back to be rejected again. A Gold case has its own switch for the Gold draw.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionService#decideCandidate` · `StarterQuestionService#reconsiderCandidate`
- **Tests**: `StarterQuestionCandidatesSettingAreaTest` · `VerifiedSentenceBecomesAnAwaitingCandidateTest`
<!-- /generated -->

#### SQ-I35 · A chat turn's sentence is judged for how worth asking it is, right after the turn answers
- **Applies to**: a chat turn's sentence, before it is checked for duplicates or run
- **Rule**: the harvest's Product skill rates it from 1 to 5, once per turn (SQ-A7), and the rating is recorded with
  the turn. No reason is written. A high rating says the sentence asks for something worth knowing
  and does not merely look data up: a cause, a comparison, a change, an idea to test. At harvest it passes at 4 or
  more, or at 3 or more when two or more distinct people asked it. The rating is kept with the candidate and shown to
  the person who decides (SQ-I33). It is shown the examples of good questions an operator keeps for the
  Universe (SQ-C6), the marks of SQ-I43, and `decide: each decision's "it is worth asking" check / each approval and
  rejection` (SQ-I34). It sees sentences and query shapes, never result rows. A turn with no rating is not a
  candidate.
- **Why**: how often a question was asked says it is common, not that it is good. A question that checks a
  suspicion and tests its likely cause in one go may be asked once and is the kind worth showing a newcomer. The
  product cannot rank those by count, so something must read the question. The person still decides (SQ-I32); this
  keeps what reaches them worth their time. One rating per question costs what the
  questions cost and no more; a judgement over a whole window at harvest made its cost, its reply and the work it
  left for the next harvest grow with the window. A reason was written for no one: the person decides on the fresh
  answer (SQ-I33).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/prompts/starter_harvest.system.prompt`
- **Tests**: `HarvestStopsReachTheReviewTest`
<!-- /generated -->

#### SQ-I36 · A sentence that repeats the pool is not a candidate
- **Applies to**: a chosen sentence that passed the judgement
- **Rule**: it is compared by meaning with the pool: the pinned Starter Questions (taken-down ones included), the Gold
  utterances and every candidate of the Universe in any state. A sentence that asks what one of them already asks, with
  or without a different date or wording, is left out. The pool includes the candidates the same harvest has already
  added. The comparison finds the pool sentences nearest by overlap of wording and decides for each whether it asks the
  same, and sees sentences, never result rows.
- **See**: SQ-I6, SQ-I22
- **Why**: the same question offered twice is a defect, and one a person already rejected would be rejected
  again. Exact repeats are caught by SQ-I22; the same meaning in other words needs a reading. Two sentences of one
  harvest that ask the same thing would otherwise both become candidates, and the next harvest would not catch them
  either, since both are then in the pool as themselves.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-I37 · A candidate passes three gates before a person sees it, in a fixed order
- **Applies to**: a chosen sentence
- **Rule**: a follow-up is first rewritten (SQ-I39). A sentence is judged (SQ-I35), then checked for duplicates (SQ-I36), then verified
  (SQ-I28). A sentence that fails one stops there and is not tried at the next. The harvest's answer says which gate
  stopped each sentence.
- **Why**: the cheap gates come before the dear one: a judgement is one decision per question and a comparison
  reads only the sentences that passed it, while a verify runs a question against the customer's data. Each sentence
  that a cheap gate stops is a run not made.

<!-- generated: spec-links — do not edit -->
- **Code**: `HarvestReport`
- **Tests**: none
<!-- /generated -->

#### SQ-I38 · A scheduled harvest starts only inside the harvest window
- **Applies to**: a scheduled harvest
- **Rule**: the operator sets the window as days of the week with hours for each, in the deployment's time zone, and
  how long to wait after the last harvest. A scheduled harvest starts only inside the window and starts no further
  LLM call or verify once the window has closed, leaving what is left for the next harvest. A harvest an operator asks
  for (SQ-C6) is not held to the window. A Universe that has set no window is not harvested on schedule: the
  utterance draw is optional, and it stays off until an operator has chosen when it may cost LLM calls.
- **See**: SQ-A7 (the judgement is not held to the window)
- **Why**: a harvest compares, rewrites and runs questions. A deployment with a single LLM shares it with the people
  asking questions, so harvest goes where they are away, such as after hours and on days off.

<!-- generated: spec-links — do not edit -->
- **Code**: `HarvestWindow`
- **Tests**: `HarvestWindowTest`
<!-- /generated -->

#### SQ-I39 · A follow-up is rewritten into a standalone sentence, and only a person's approval lets it stand
- **Applies to**: a chat turn whose sentence leans on earlier turns of its session
- **Rule**: it is rewritten by the agent from the earlier turns of that session, never from later ones. A second
  reading rejects a rewrite that adds a constraint the conversation does not support. A rewrite that stands goes
  through the gates like any sentence and, if it passes, becomes a candidate marked as rewritten, with the turns it
  rests on kept. The rewrites of one harvest are limited; the rest wait for the next.
- **Also**: the rewrite is the Product skill `Utterance Rewrite`, which `Starter Harvest` loads for each follow-up
  (PTG-A1): the same earlier turns only, the same second reading, and a rewrite that adds a constraint the conversation
  does not support, or a value of the answer's SQL the conversation never said, does not stand.
- **See**: SQ-I26, SQ-I33
- **Why**: people keep one session open the whole day, so many of the sharpest questions are asked as follow-ups. Leaving
  them out loses what a long conversation made precise. The product composes this sentence, which is why it stands
  only as a candidate and the person decides seeing the conversation it came from.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/resources/skills/utterance_rewrite.md`
- **Tests**: `VerifiedSentenceBecomesAnAwaitingCandidateTest`
<!-- /generated -->

#### SQ-I40 · A candidate keeps who typed it, and the person who decides is not shown
- **Applies to**: every candidate
- **Rule**: it keeps its author and its askers. For a rewritten follow-up the author is who typed the follow-up. The
  person who reviews it is not shown who they are; the operators' view of askers (SQ-C8) is where they are.
- **Why**: knowing who asks good questions is worth having, and the record of authors makes it possible. A reviewer who
  knows the author is swayed by the person; the sentence and its answer are what they are to judge.

<!-- generated: spec-links — do not edit -->
- **Code**: `UtteranceDrawStore#Candidate` · `UtteranceReviewDto#awaitingOf`
- **Tests**: `VerifiedSentenceBecomesAnAwaitingCandidateTest`
<!-- /generated -->

#### SQ-I32 · Only an approved candidate is drawn
- **Applies to**: the utterance draw
- **Rule**: the draw picks only approved candidates. An awaiting or rejected one is never drawn, however many are
  awaiting. With no approved candidate nothing is drawn. An approved candidate stays drawn until an operator
  reconsiders it; no later harvest verifies it again.
- **Why**: a drawn sentence is put in front of everyone in the Universe as a query that runs. What the product can
  compute (several people asked it, it answered with rows) says it is common and answers, not that its answer is good
  or typical of the business; a person who knows the business says that. When no one decides, nothing is drawn:
  the safe side. Verifying again would cost an LLM-heavy run per approved sentence on every harvest; the operator
  reconsiders one that stops answering.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionChatViewService#forCaller` · `UtteranceDrawStore#approvedSentences`
- **Tests**: `StarterUtteranceDrawTest` · `VerifiedSentenceBecomesAnAwaitingCandidateTest`
<!-- /generated -->

#### SQ-I33 · A candidate is put to a person with the answer a fresh run gave
- **Applies to**: reviewing an awaiting candidate
- **Rule**: the person sees, with the candidate: the sentence, and for a re-dated one the sentence it came from; how
  many distinct people asked it and when last; its rating (SQ-I35); and the final answer and tables
  of the run that verified it (SQ-I28) with the time it ran and how long it took; and for a rewritten follow-up, the
  turns it rests on (SQ-I39). The person is not shown who typed it (SQ-I40). A candidate is not put to a person
  without that answer: one whose answer is not known for the person's role is not listed to them, they see how many
  there are, and they cannot decide it. One whose answer is known for no role holds no place in the queue, and a new
  verify of its sentence replaces it. Only a person who may edit the Semantic Layer reviews and sees it, in their own Universe
  (SQ-I4). Starter Questions are not versioned, so review involves no Branch and no approver or maintainer.
- **See**: SQ-I28
- **Why**: a good question that answers badly is no good first question, and only the answer shows that; the question
  alone cannot be judged. The answer is customer data, so it goes to those who already work with the Universe's data
  definitions.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionAuthoringController#reviewUtteranceDraw` · `UtteranceReviewDto`
- **Tests**: `StarterQuestionCandidatesSettingAreaTest` · `VerifiedSentenceBecomesAnAwaitingCandidateTest`
<!-- /generated -->

#### SQ-I34 · Every decision is kept with its reasons, its comment and what the person was shown
- **Applies to**: approving, rejecting and reconsidering
- **Rule**: a decision keeps who decided, when, approve or reject, the answer to each review check, an optional comment
  and what the person was shown: the sentence, the asker count, the judgement and the run behind the answer. The
  judgement is kept whole. The
  review checks are fixed: it reads alone; it names no one; it is worth asking; its answer is right and useful; its
  answer is worth waiting for; it fits this business; it is timely today. A rejection fails at least one check; an
  approval passes all seven. Any decision may carry a comment. Reconsidering keeps the earlier decisions.
- **Why**: how people decide becomes criteria only when it is recorded. These records are the one labelled set for
  judging how well harvest chooses, and the material from which the way people review can be written down and later
  tried by an agent beside them (§6). A comment alone cannot be counted; ticked checks can; and a comment says what
  the checks do not.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionService#decideCandidate` · `UtteranceDrawStore#CHECKS` · `UtteranceDrawStore#Decision`
- **Tests**: none
<!-- /generated -->

#### SQ-I41 · A person can be left out of harvest
- **Applies to**: harvesting
- **Rule**: a Universe keeps a list of excluded users. A harvest does not read their chat turns, and they do not count
  among the people who asked: not in the same-shape groups (SQ-I24) and not in any asker count, turns from
  before they were excluded included. The harvest's answer says how many turns were left out for this.
- **Why**: testers repeat the same question on purpose. Two testers asking one thing would pass the two-asker line
  (SQ-I35) and fill the queue with test traffic; counting them as one is not enough when there are several. Naming the
  person is the one reliable way to say who is not "this deployment's people".

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionService#saveExcludedUsers`
- **Tests**: `VerifiedSentenceBecomesAnAwaitingCandidateTest`
<!-- /generated -->

#### SQ-I42 · Where every sentence stopped is kept
- **Applies to**: sentences that reached the gates
- **Rule**: the review surface keeps each with where it stopped, the judgement it carried, the pool sentence it repeats,
  the askers then, what gave the judgement (how it was decided, its prompt version and the model) and when. A line is
  added only when where it stops changes. One that stopped for the verify limit, the window or a full queue is taken up
  by the next harvest with no new question needed; one that stopped on its rating goes on when more people ask it.
  A line older than the window is dropped, unless a person marked it (SQ-I43).
- **Also**: on quring the harvest (SQ-A8) puts them up together on a card, and they are kept once the harvest Operator
  applies it. Only the harvest Operator records a harvest.
- **Why**: keeping where every sentence stopped, not only the ones a person sees, is what lets a person later say whether
  it was right to leave a sentence out (SQ-I43).

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionService#recordHarvestStops` · `UtteranceDrawStore#ledgerOf` · `UtteranceDrawStore#watermarkOf`
- **Tests**: `HarvestStopsReachTheReviewTest`
<!-- /generated -->

#### SQ-I43 · A person marks whether the agent was right to leave a sentence out
- **Applies to**: sentences the harvest left out before a person saw them
- **Rule**: the review surface lists the sentences left out for a low judgement, a repeat of the pool, a date that
  cannot be said relative to today, or a verify that gave no result, with the judgement it was given. Sentences nobody
  has marked come first. A person marks one "right to leave out" or "should have kept", with an optional comment. Every
  mark keeps who and when and is added to the earlier ones, never over them. The surface counts, for each way the
  judgement was given, the marks and the approved and rejected candidates that passed it. A sentence left out only for
  the verify limit or a full queue is not listed: nothing judged it.
- **Why**: the agent's judgement is what stands between thousands of turns and a person; nobody can tell how well it
  does from the sentences that got through. For the first runs a person checks what it left out, and the marks are
  examples the judgement is shown (SQ-I35) and the labelled set the later automatic review is tried against
  (SQ-I34).

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionAuthoringViewService#filteredOf` · `StarterQuestionAuthoringViewService#statsOf` · `StarterQuestionService#evaluateJudgement`
- **Tests**: `HarvestStopsReachTheReviewTest` · `StarterQuestionReviewViewsTest`
<!-- /generated -->

#### SQ-I44 · On quring, an app's Starter Questions join a person's empty conversation while the app is visible to that person
- **Applies to**: the optional `starters` of an App manifest, and the list quring's empty conversation offers (SQ-C13)
- **Rule**: an app manifest may carry `starters`, an ordered list of Starter Questions; none means an empty list. The list has SQ-I6's and SQ-I7's limits — at most 10, each at most 200 characters once trimmed, each wording once — and a manifest that breaks them is refused whole (an app published through the API is answered 400, an app imported from a directory is skipped with its reason). While an app is visible to a person — listed in that person's apps (QAP-C2) — its `starters` join that person's list, apps in the order of their ids, a wording once. An app that is not visible to a person adds nothing to that person's list, whoever else sees it: the judgement that lists an app is the one that offers its `starters`. A source that cannot be read gives nothing and the others are still offered (SQ-I3).
- **See**: SQ-C13 · QAP-C2 · SQ-I3 · SQ-I6 · SQ-I7
- **Why**: what is worth asking first often belongs to an app, and an app is only as present as the person's own list of apps — a sentence from an app the person cannot open would point at something they cannot reach, and a sentence only one person's app gave must not appear in another's list.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppManifest.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppStarters.java`
- **Tests**: none
<!-- /generated -->

#### SQ-I45 · On quring, a person's Universe's Starter Questions join their empty conversation when the attached data server offers them
- **Applies to**: the list quring's empty conversation offers (SQ-C13), on a deployment with a data server attached
- **Evaluation**: first matching row, top to bottom

| # | Condition | offer |
|---|---|---|
| 1 | no data server is attached | nothing from the Universe |
| 2 | the person's account cannot be used | nothing from the Universe |
| 3 | the data server serves no prompt without arguments to this person | nothing from the Universe |
| 4 | the data server's `prompts/list` fails or the server cannot be reached | nothing from the Universe, and the apps' lines are still offered (SQ-I3) |
| 5 | otherwise | the titles of its prompts without arguments, as the data server gives them (its Starter Questions, pinned, then drawn; SQ-C12), after the apps' lines, a wording once; at most 25 lines, each at most 200 characters |

- **Also**: the read goes out with a token quring mints for that person at that moment, so the data server answers with the person's own Universe and permissions, and it leaves that person's audit line. The list can be redrawn exactly when the Universe's part says so (SQ-I19) — the list's `_meta` `com.daquv.quvi/redrawable`, since MCP has no standard place for it; the apps' part is never drawn. A prompt is not a tool: no orchestrator is offered it as one.
- **See**: SQ-C13 · SQ-I44 · SQ-C12 · SQ-I3 · SQ-I17
- **Why**: the person responsible for a Universe picks what is worth asking of its data (SQ-I1), and a person who opens a conversation on quring faces the same empty screen as on the chat screen. The Universe's lines go last because its drawn lines change on every read and must not push aside lines an app chose (SQ-I17). The cap is what one Universe can give: 10 pinned (SQ-I7) and three draws of up to 5 each (SQ-I17, SQ-I20).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/starterquestion/ServerPromptStarterQuestions.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### SQ-C1 · Listing (user)
- **Applies to**: reading the list for the empty screen
- **Rule**: no input; the Universe comes from the caller's identity, not the request. Shown Starter Questions in the
  operator's order, and the drawn ones (SQ-I17, SQ-I20), and whether a redraw can change them (SQ-I19). No Universe gives an
  empty list, not a refusal (SQ-I3). Fill always hands over the whole sentence (SQ-I2).
- **Why**: SQ-I1, SQ-I3.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionChatViewService#forCaller` · `StarterQuestionRepository#findByUniverseIdAndActiveOrderBySortOrderAscStarterQuestionIdAsc` · `StarterQuestionService#listForCaller`
- **Tests**: `StarterQuestionScopeTest`
<!-- /generated -->

#### SQ-C2 · Authoring (operator)
- **Applies to**: add, edit, move, take down, put up, delete
- **Rule**: each holds only in the caller's own Universe (SQ-I4) and rebuilds its whole list. Move renumbers by the
  **place in the current list**, not the stored order value (SQ-I9).
- **Why**: SQ-I4, SQ-I9.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionAuthoringController` · `StarterQuestionService#moveDown` · `StarterQuestionService#moveUp` · `StarterQuestionService#requireOwned` · `UniverseScopeGuard#requireUniverse`
- **Tests**: `StarterQuestionScopeTest`
<!-- /generated -->

#### SQ-C3 · Look up and marking backing
- **Applies to**: each Starter Question on the authoring screen
- **Evaluation**: first matching row, top to bottom

| # | Condition | mark |
|---|---|---|
| 1 | look up itself failed | unchecked; the list still comes whole, with the fact that look up failed |
| 2 | a same-utterance Gold case is in the same Universe's active main | backed, with the last run's judgment; no judgment is not a failure |
| 3 | otherwise | not backed |

- **Also**: given several utterances, look up answers only those with a Gold case. **Others are left out, not
  filled with empty values.**
- **Why**: filling would blur "not backed" and "backed, no judgment". Backing is a side matter to someone editing
  questions, so the list comes whole; but an empty value would read as "not backed", that is "take it down" (SQ-I14).

<!-- generated: spec-links — do not edit -->
- **Code**: `GoldEvalCaseLookupService#byQuestion` · `StarterQuestionAuthoringViewService#board` · `StarterQuestionBoardDto`
- **Tests**: `GoldTestLookupByWordingTest`
<!-- /generated -->

#### SQ-C4 · Import
- **Applies to**: starting a Starter Question from a Gold case
- **Rule**: the chosen Gold's utterance becomes the draft's wording: left as is, backed at once; one character
  changed, not (SQ-I13). A capped list of Gold cases to choose from **shows the total count**.
- **Why**: a silently cut list looks complete, and people recreate existing Gold.

<!-- generated: spec-links — do not edit -->
- **Code**: `GoldEvalCaseLookupService#pageOf` · `StarterQuestionAuthoringViewService#goldCases` · `StarterQuestionGoldCasesDto`
- **Tests**: `GoldTestLookupByWordingTest`
<!-- /generated -->

#### SQ-C5 · Draw settings (operator)
- **Applies to**: setting a Universe's draw slot count
- **Rule**: holds only in the caller's own Universe (SQ-I4); 0 to the cap, and 0 removes the setting. The operator
  can see the slot count and how many candidates there are now, counted by SQ-I18; a count that cannot be read
  is unknown, not zero.
- **Why**: turned on with no candidates, nothing is drawn; the operator should see that when setting it.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionAuthoringController#saveGoldDraw` · `StarterQuestionBoardDto` · `StarterQuestionService#saveGoldDraw`
- **Tests**: `UtteranceDrawStoreUnreadableTest`
<!-- /generated -->

#### SQ-C6 · Utterance draw settings and review (operator)
- **Applies to**: the utterance draw on the authoring surface
- **Rule**: holds only in the caller's own Universe (SQ-I4). The operator sets the simple and compound slot counts (0
  removes the setting). Saving the counts again makes the saver the Operator (SQ-I28). A count or list that cannot be
  read is unknown, not empty.
  - **Review**: the awaiting candidates are listed with their evidence (SQ-I33), the most asked first, and the operator
    can see the number awaiting. Approved and rejected candidates are listed too, each with
    what was decided and why (SQ-I34), and can be reconsidered.
  - **Examples**: the operator keeps examples of good questions for the Universe, which the judgement is shown
    (SQ-I35).
  - **Harvest window**: the operator sets the window (SQ-I38) and the waiting time after a harvest.
  - **Excluded users**: the operator lists the people harvest leaves out (SQ-I41) and may add one from the list of
    who asks good questions.
  - **Left out automatically**: a list of the sentences harvest left out, each with its judgement, where a person marks
    whether that was right (SQ-I43), and for each prompt version how those marks and the decisions came out.
  - **Harvest**: the surface shows the harvest's Operator, with why verification cannot run when that Operator can no
    longer run it (SQ-I28).
- **Also**: the operator tools read all of it with `ReadStarterQuestions`: the board and its draw counts in the areas of the
  Starter Questions, the Gold cases a question can be taken from, and the candidate review's left-out sentences, people and
  judgement agreement, and the examples the judgement is shown (SQ-I35), as views of the candidates area, which only a
  Semantic Layer Editor reads.
- **Why**: with people deciding, "why is nothing waiting" and "why was this one left out" need an answer the
  operator can see. Showing the sentence a re-dated one came from lets the operator see what the product changed.

<!-- generated: spec-links — do not edit -->
- **Code**: `HarvestReport` · `StarterQuestionAuthoringViewService#review` · `StarterQuestionGoldCasesView` · `StarterQuestionReviewViews`
- **Tests**: `StarterQuestionReviewViewsTest` · `UtteranceDrawSettingsColumnsMigrationTest` · `UtteranceDrawStoreUnreadableTest`
<!-- /generated -->

#### SQ-C7 · Deciding a candidate (operator)
- **Applies to**: approve, reject and reconsider
- **Rule**: input: the candidate, the decision, the answer to each review check, and an optional comment. It holds
  only for a person who may edit the Semantic Layer, in their own Universe (SQ-I4, SQ-I33). It is refused when the
  candidate is no longer awaiting for an approve or reject, saying who decided and when, when an approval passes fewer
  than all the checks, when a rejection fails none (SQ-I34), and when the verify's answer is not known for the
  person's role (SQ-I33). Approving or
  reconsidering takes effect on the next read of the empty screen's list.
- **Why**: two operators may review at once; the second must see that the first decided, not overwrite it silently. A
  rejection that fails no check would leave no reason to count.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionAuthoringController#decideUtterance` · `StarterQuestionService#decideCandidate`
- **Tests**: none
<!-- /generated -->

#### SQ-C8 · Who asks good questions (operator)
- **Applies to**: the operators' view of askers
- **Rule**: only a person who may edit the Semantic Layer sees it, in their own Universe (SQ-I4). For each person who
  authored a candidate in a period the operator picks it shows how many candidates they authored, how many were
  approved and rejected, and the mean judgement. A person with fewer than `decide: 3 / 5` decided candidates is not
  listed. It lists those whose questions were approved most and ranks no one from the bottom.
- **Why**: the aim is to find who asks good questions, to learn from them or ask them for examples. Approval and
  judgement describe questions, not people, and a list of the weakest would turn the same numbers against people who
  are only starting. It stays off every screen ordinary users reach.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionAuthoringViewService#usersOf`
- **Tests**: none
<!-- /generated -->

#### SQ-C9 · Listing through the data surface (user)
- **Applies to**: reading a person's list from the MCP data surface
- **Evaluation**: first matching row, top to bottom

| # | Condition | list |
|---|---|---|
| 1 | the deployment has not turned the read on | the read is not offered: it is not listed, and a call to it is an unknown tool, as on a deployment without it |
| 2 | the caller's Tool Policy on the data surface closes it, or an operator hid it | the read is not listed, and a call to it is refused (MSF-ID8, MSF-ID13) |
| 3 | otherwise | exactly what SQ-C1 gives the same person: their Universe's shown Starter Questions and the drawn ones, in order, and whether a redraw can change them |

- **Also**: off by default. It takes no argument: the Universe and the access to it come from the caller's token, never the request, so a caller never reads another Universe's sentences. A list that cannot be read is empty, not an error (SQ-I3). Each call leaves the caller's Audit Log line as a read. Backing is not shown (SQ-A4). The read is for a client that draws its own empty conversation screen.
- **See**: SQ-C1 · SQ-I1 · SQ-I3 · SQ-A3 · MSF-DC2
- **Why**: a client that draws its own empty conversation (quring's, SQ-I45) must offer the same first questions as the chat screen, and only the data service knows a Universe's list and the person's access to it. It changes what every existing deployment's data surface offers, so a deployment turns it on.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `McpStarterQuestionToolTest`
<!-- /generated -->

#### SQ-C12 · Listing as MCP prompts on the data surface (user)
- **Applies to**: `prompts/list` and `prompts/get` on the MCP data surface
- **Rule**: the list is exactly what SQ-C1 gives the same person — their Universe's shown Starter Questions and the drawn
  ones, in order, and whether a redraw can change them — one prompt per sentence, without arguments, the sentence as its
  title. Getting one gives that sentence as the person's message. Unlike SQ-C9 it is served on every deployment with the
  data surface: it adds no tool to any model's catalog.
- **Also**: the Universe comes from the caller's token. A list that cannot be read is empty (SQ-I3). A screen that draws
  the empty conversation from the list hands the sentence to the person to edit (SQ-A1); a person who invokes the prompt
  as a slash command in their own client sends it by that act. A drawn sentence a redraw replaced is no longer gettable:
  the client reads the list again.
- **See**: SQ-C1 · SQ-C9 · SQ-I3 · SQ-A1 · MSF-DC5
- **Why**: every client that draws an empty conversation — quring's or any other — offers the same first questions
  through MCP's standard place, without knowing a tool of this service by name.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpStarterQuestionPrompts`
- **Tests**: none
<!-- /generated -->

#### SQ-C13 · quring's empty conversation offers its visible apps' Starter Questions, then its Universe's
- **Applies to**: reading the Starter Questions for an empty conversation on quring
- **Rule**: the visible apps' Starter Questions (SQ-I44), then the person's Universe's (SQ-I45), each wording once. Only the Universe's part may be drawn, so reading again gives the same unless that part says it can change. A source that cannot be read gives nothing and the other is still offered, never a refusal (SQ-I3).
- **Also**: the empty conversation shows them inside its composer, one at a time, as the chat screen does (SQ-I19): Tab with nothing written fills the input with the one showing and stops there (SQ-A1). What is sent opens the conversation with it as its first message, the same path as anything typed later (SQ-I2).
- **See**: SQ-I3 · SQ-I44 · SQ-I45
- **Why**: the list decorates the screen; a conversation blocked or an error shown for it loses more than the list gives (SQ-I3).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/starterquestion/StarterQuestions.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### SQ-A1 · A Starter Question is handed over for editing, never sent by choosing it
- **Applies to**: sentences offered as a first question
- **Rule**: choosing one only hands its sentence to the person to edit, as the setup flow does with the person's
  chosen sentence; it is sent only when the person sends it.
- **Why**: stopping there leaves the person free to change the sentence before sending it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-A2 · Reading never fails; writing refuses
- **Applies to**: the two directions of this domain
- **Rule**: reading follows SQ-I3, writing SQ-I4.
- **Why**: one decorates the screen and may be absent; the other puts a sentence into a Universe, so passes only
  when sure.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionService#listForCaller` · `StarterQuestionService#requireOwned`
- **Tests**: `StarterQuestionScopeTest`
<!-- /generated -->

#### SQ-A3 · Starter Questions belong to the Universe, but one channel reads them
- **Applies to**: a deployment with the browser channel off
- **Rule**: **no reading surface of its own; the authoring surface stays.** The data surface serves the list as prompts
  (SQ-C12) and its read (SQ-C9) stands for whichever channel draws the empty conversation.
- **Why**: that screen is the list's only consumer on the deployment itself. Authoring belongs to the Universe regardless of channel.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionAuthoringController`
- **Tests**: none
<!-- /generated -->

#### SQ-A4 · Backing is shown only to operators
- **Applies to**: the user screen
- **Rule**: no backing is shown.
- **Why**: "this question has a test" is an operating matter; to a user, an unreadable symbol.

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionChatDto`
- **Tests**: none
<!-- /generated -->

#### SQ-A5 · Drawn Gold is shown as registered; a drawn utterance is re-dated
- **Applies to**: dates in drawn sentences
- **Rule**: a Gold case's utterance is drawn with its dates as they are; a candidate is re-dated (SQ-I27).
- **Why**: a Gold utterance is a test's fixed input, and its pass holds for that sentence only; re-dated, it would be
  shown with a pass that is not its own. A candidate carries its own run and its own approval instead (SQ-I28,
  SQ-I32).

<!-- generated: spec-links — do not edit -->
- **Code**: `StarterQuestionChatViewService#forCaller`
- **Tests**: none
<!-- /generated -->

#### SQ-A6 · A drawn utterance is found by the product and vouched for by a person
- **Applies to**: who decides what is offered on the empty screen
- **Rule**: a pinned Starter Question is written and added by a person. A drawn utterance is found, re-dated and
  verified by harvest, and is drawn only once a person approves it (SQ-I32). The person turns the draw on, approves,
  rejects and reconsiders; harvest never decides.
- **Why**: harvest brings evidence, and a person who knows the business weighs it. What harvest does and what the
  person sees are separate so that the evidence can improve without the decision moving.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-A7 · The judgement is made once per turn, at any hour; the rest of harvest waits for its window
- **Applies to**: when the gates run
- **Rule**: the judgement (SQ-I35) is made once per turn, at any hour: as each turn ends where the harvest Operator
  sets a trigger on finished turns for it, and otherwise when a harvest first reads the turn (PTG-C4). Rewriting, the
  duplicate check and verifying run in a harvest, held to the harvest window (SQ-I38).
- **Why**: a judgement is one decision over a turn's own sentence, cheap enough to make whenever it is asked for. A
  verify runs a whole question against the customer's data and a rewrite writes a sentence, so they go where the people
  asking are away.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SQ-A8 · The harvest is the harvest Operator's, on quring; the data service keeps the candidates and the decisions
- **Applies to**: who harvests a Universe on schedule
- **Rule**: the data service never harvests on its own (DEP-D22). The Universe's harvest Operator harvests with the
  Product skill `Starter Harvest`, run by a scheduled Conversation Trigger they own, as themselves and under their
  model (PTG-A1). The candidates and the decisions are the data service's.
- **Also**: the skill's harvest is the whole harvest: it judges (SQ-I35), rewrites (SQ-I39), compares with the pool
  (SQ-I36), verifies (SQ-I28), records where each sentence stopped (SQ-I42) and puts what passes to a person, on cards
  the person applies through the Starter Questions tools; it reads quring's turns of people only (PTG-C3).
- **Why**: the data service calls no LLM, and two harvests of one Universe would each withdraw what the other left
  awaiting and put the same sentence up twice. The harvest is work the person the Universe chose to run it sets up for
  themselves, in their own conversations, not a feature quring runs.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Follow-up questions after an answer**: made by that answer, not chosen for the Universe; same screen, another domain.
- **Writing sentences**: the product composes a sentence only to rewrite a follow-up into a standalone one (SQ-I39), and
  that stands only once a person approves it. Otherwise the utterance draw picks sentences people typed and changes only
  their date phrases (SQ-I27).
- **Ranking by usage**: usage chooses candidates (SQ-I24) but never reorders the shown Starter Questions, and what people
  do with them on the empty screen is not read.
- **An agent that reviews candidates**: no agent approves or rejects today. Decisions are kept with their checks and
  evidence (SQ-I34) so how people decide can be written down as criteria, and so an agent can be tried beside them,
  proposing and being compared with the person's decision, before it decides anything.
- **A reason for the judgement**: none is written (SQ-I35).
- **Per-person or per-team personalization**: one list per Universe. On quring an app visible to a person may add
  lines before it (SQ-I44); that list is the app's, not the Universe's.
- **Producing, reviewing or judging Gold cases**: the Gold domain owns them (SQ-I15); this domain reflects backing.
- **Verifying a Starter Question gets an answer**: the test harness judges; this domain only shows that judgment.

## Appendix

### Open questions

- **SQ-C8 — how many decided candidates before a person is listed?** `decide: 3 / 5`. Fewer lists people on chance;
  more leaves a small deployment with no list.
- **SQ-I35 — which decisions are examples the judgement is shown?** `decide: each decision's "it is worth asking"
  check / each approval and rejection`. A rejection often fails on the answer, not the question (SQ-I34): taking every
  rejection as "not worth asking" teaches the judgement what the verify run is for. The check says only what the
  judgement is asked.
- **SQ-I28 — is a recent verify run reused instead of running the sentence again?**
  `decide: run anew / reused if recent enough`. Reuse spares the customer's database and the harvest's run limit,
  but rarely applies: a candidate withdraws only when no one asks it for 90 days. If reused, it must also settle how
  recent is enough, and that the run was the same Operator's on the same active main. A sentence with a relative
  date ("yesterday", "last month") asks another period once the day or month turns, so an older run is no evidence
  for it.
