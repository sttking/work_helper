# Decision Node — Business Intent

> ID prefix: DN
> Related: ADR [`h3qx7m`](../adr/h3qx7m-a-decision-takes-the-shape-of-jev-s-api.md) (the shape of a decision follows Jev's API) ·
>   `column_label_gate.md` (Column Labels, which LABEL_REVIEW judged) · `starter_question.md` (STARTER_HARVEST, SQ-I35) · `agent.md` (node config) · `trace.md` (where a turn's decision
>   input is read from).

## 1. Purpose / Why

Some Agent nodes end by picking one of a fixed set of choices. What a person says the right pick is, item by item, is
worth keeping: it is the measure the node's picks are held against. The Training Set keeps those answers per Version,
as Training Examples, so they travel with the Branch that changes the node and are read and edited by the agent.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| USED / EXCLUDED | Whether a Training Example counts in its Training Set. |
| answered / unanswered | Whether a person picked a Training Example's answer. Only USED and answered examples count as the Training Set's answers. |

### Actions

| Action | Meaning |
|---|---|
| decide | Answer one question of a Decision Node. |
| generate | Ask the node's LLM for its verdict, structured output included. |
| sample | Draw, at random and per choice the Decision Head picked, items of a node's recorded turns as unanswered Training Examples. |
| pick | A person sets a Training Example's answer. |
| exclude | A person sets a Training Example to EXCLUDED. |
| record | Store, with the turn, what a Decision Node decided and from what input. |
| reject | Refuse a request with an explicit error, writing nothing. |
| offer | Open an operation to the operator tools, as a tool or as a confirmation card the person confirms (UX-I20). |
| raise | Show a person a confirmation card for them to confirm; it writes nothing. |
| apply | Carry out a card's write as the person who confirmed it. |

### Other terms

- **Decision Node**: an Agent node whose question has a fixed set of choices. It stays an Agent node: its prompts,
  LLM, switch and generation are the node's own (PL). LABEL_REVIEW is one: per result column, keep the turn's Column
  Label as it is, keep it with the question-only words taken out (reword), or hold it. ANALYSIS_INTENT is another: per
  finished question, what analysis it asks for, or none (DN-I12). SCHEMA_LINKING (**Schema Linking**) is a third:
  per candidate Semantic Table, whether the SQL that answers the question should read it. EXPRESSION_LINKING
  (**Expression Linking**) is a fourth: per Expression in the scope of the chosen Semantic Tables, whether the SQL that
  answers the question should use it. STARTER_HARVEST is a fifth: per finished turn, how worth asking its sentence is as a
  first question, whether it reads alone and whether it names no one (DN-I21).
- **Classification** and **Linking**: the two kinds of Decision Node. A Classification node picks one of its choices for
  an item. A Linking node picks, among a question's candidates, every one the next step needs; a Linking
  node's first choice is "needed". SCHEMA_LINKING and EXPRESSION_LINKING are Linking; LABEL_REVIEW, ANALYSIS_INTENT
  and STARTER_HARVEST are Classification.
- **decision**: one decision input and one or more named **questions** asked of it — the shape of a request to Jev's
  API (TypeSafe's System One), where the decision input is its text and each question is one of its questions (DN-I13).
  LABEL_REVIEW asks one question per result column of a turn.
- **question type**: what a question asks, one for one with Jev's three types.

| Type | Jev's type | Asks | Answer | Labelled answer |
|---|---|---|---|---|
| `CHOICE` | `choice` | one of K named options, each with a criterion | the picked option, its probability (confidence) and every option's probability | the option's name |
| `YES_NO` | `noul` | a yes-or-no question | the probability of yes | `true` or `false` |
| `SCORE` | `score` | one of K ordered levels | the expected level counted from 0, and every level's probability | the level's position, from 0 |

  LABEL_REVIEW's and ANALYSIS_INTENT's questions are `CHOICE`.
- **question**: a name, a type, instructions, and for `CHOICE` its options with their criteria, for `SCORE` its levels
  in order.
- **choice**: an option's name, called its meaning (`asis`, `reword`, `hold`), and its **label**, the one-token name at
  the answer slot (`A`, `B`, `C`). The meaning is what is stored; the label belongs to the prompt. A `YES_NO` question
  has the two choices `true` and `false`; a `SCORE` question has one choice per level.
- **decision input**: what fills the node prompt's variables — for LABEL_REVIEW the turn's column list, the question,
  the SQL and the Semantic Layer references, with each question's column and the turn's label for it; for
  ANALYSIS_INTENT the question, the conversation's earlier questions and the end of the answer just before it.
- **item**: one question of one decision. A Training Example and a served pick are per item.
- **analysis intent**: what ANALYSIS_INTENT picks for a question — `not_analysis` (the returned rows answer it as they
  are) or `analysis` (it asks for more than reading the result, a question to compare groups, periods or items included even when the rows side by side answer it). A turn judged before the node
  told five kinds of analysis apart is read as `analysis` (ADR vzmn8a).
- **answer slot**: the position right after the prompt ends with the choices and "answer with one letter".
- **Decision Head**: a stored weight, per choice, that scored a node's choices from the model's hidden state at the
  answer slot. The turns it scored keep what it picked for each item.
- **analysis review**: an analyst's record, on one finished turn, of what caught them in its analysis answer, in their own
  words — the places in the turn they reacted to, what they would have done instead, and criterion candidates (DN-C7).
  It has no fixed items: criteria come out of accumulated reviews.
- **Training Set**: one Decision Node's Training Examples on a Version — the ones that Version uses (DN-I16).
- **Training Example**: one item's decision input and question, and the answer a person picked, with its source (`TRACE`, `MANUAL`,
  `TESTCASE` or `SAMPLE`), its state, a memo and, when drawn from a turn, the verdict the turn reached as a **reference** and, when
  a head scored the item, the **served pick**.
- **served pick**: the choice a Decision Head picked for an item in service, with the head's id. It differs from the
  verdict when the head picked a choice that needs generated words (reword), since the verdict is then generation's.

## 3. Invariants

#### DN-I3 · A Training Example's answer is picked by a person
- **Applies to**: every Training Example
- **Rule**: an example drawn from a turn comes in unanswered. The verdict its turn reached is kept beside it as a
  reference and is never copied into the answer, by sampling or by anything else. Only a person picks or clears an
  answer, and an answer outside the node's choices is rejected.
- **Also**:
  - a node whose verdicts would pull a person's pick shows no reference until an answer is picked; LABEL_REVIEW shows
    it, ANALYSIS_INTENT does not. A `SAMPLE` example shows none until answered
    on every node
  - an item becomes one Training Example once: sample skips the items of a turn already taken
  - on a node whose candidates are judged together, a person who answers a turn at once answers every candidate of
    it, however many: the ones picked get the first choice, the rest the second. A turn that cannot be read whole is
    not offered for an answer, since a turn answered in part holds only part of its candidates
- **Why**: the generated verdict is not a trustworthy label: it froze period-value columns it should have held, and it
  dropped columns from its reply. A set labelled by it carries its mistakes.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecisionTrainingSetService#answerOf`
- **Tests**: `DecisionTrainingSetTest` · `ListTrainingExamplesHidesServedPickTest` · `PickTrainingExampleAnswersHandlerTest` · `ShowsTheEarlierExchangesTheRunAttachesTest`
<!-- /generated -->

#### DN-I8 · Training data stays in its Universe and its deployment
- **Applies to**: Training Examples
- **Rule**: each belongs to one Universe and is read and written only from it. Training Examples are a Version's
  values (DN-I16). Decision inputs are customer data: they are stored sealed at rest, never logged, and never leave
  the deployment.
- **Why**: the examples are trace content of that Universe's users.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecisionTrainingController` · `DecisionTrainingTeardown`
- **Tests**: `DecisionTrainingSetTest`
<!-- /generated -->

#### DN-I11 · Sampled items are drawn per choice the head picked
- **Applies to**: sampling items of a node's recent turns that a Decision Head scored
- **Rule**:
  - a person samples: from the node's recent turns, up to a chosen number of items (1–50) per choice the head picked,
    drawn at random, come in as unanswered `SAMPLE` examples
  - on a Linking node (SCHEMA_LINKING, EXPRESSION_LINKING) a draw takes a turn whole, every candidate of it: turns are
    drawn at random until each choice has the chosen number of items, and a turn with any item already in the Training
    Set is not drawn
  - each sampled turn is its own item: a question asked again in a later turn is drawn even when an earlier turn of
    the same question is already in the Training Set
- **Why**: turns picked by hand — the ones an operator named or a trace showed decided wrong — are a skewed sample,
  and a turn the head sent the wrong way (a "no" that stops later steps) is seen by no one, so picks are drawn per
  choice. A Linking example is one candidate of a list judged together, and a turn is drawn as one prompt: a few
  candidates of a turn would hold a cut list that is never asked (DN-I13).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `DecisionTrainingSetTest`
<!-- /generated -->

#### DN-I12 · Analysis intent is judged on a finished question and left on the turn
- **When**: the Analysis Intent skill reads a finished turn — run by a Conversation Trigger on finished turns, as the trigger's owner (PTG-A1)
- **Evaluation**: first matching row, top to bottom

| # | Condition | decide |
|---|---|---|
| 1 | the turn did not complete (it waits for an answer, failed or was canceled) | no |
| 2 | no person asked it at the top of a turn: a test, Trigger or console conversation turn | no |
| 3 | otherwise | yes, after the answer and apart from it, by generation under the owner's model; record the analysis intent with the turn once (PTG-C4) |

- **Also**:
  - generation reads the question with up to three earlier questions of the same conversation, oldest first, and the last
    1,500 characters of the answer to the turn just before it
  - a question that builds on an earlier one is read with it. A follow-up that changes the earlier question's period,
    subject, condition or breakdown is decided as the one question that results, so it takes the earlier question's
    intent; a reply to options the previous answer offered is decided by the option it picks; asking to show a result
    already given in another form (a report, a graph, a table, a chart adjusted) is `not_analysis`. A question that does
    not build on the earlier ones is decided on its own and inherits no intent
  - a decision that fails, or a reply that names no analysis intent, records nothing; the answer is never touched
  - no deployment setting turns it on
- **Why**: an analysis answer is worth a reviewer's time only when the question asked for an analysis. The judgment
  picks analysis or not and no type, since no review reads one and a type is a boundary a labelling person cannot settle
  either (ADR vzmn8a). It runs after the answer and apart from it, so it costs the person nothing. The earlier questions
  settle what a short follow-up asks, and the previous answer settles what a reply to its options picks: a person who
  answers "option 1" names nothing the questions hold. Inheriting intent wholesale would make every follow-up of an
  analysis an analysis, and a conversation moves between analyses and plain lookups; so a follow-up takes the intent
  only of the question it changes, and a change of form takes none (ADR c8fdlm).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/resources/skills/analysis_intent.md`
- **Tests**: none
<!-- /generated -->

#### DN-I21 · STARTER_HARVEST rates a finished turn's sentence and leaves the rating on the turn
- **When**: the Starter Harvest skill reads a turn — when the harvest first reads it, or as the turn ends when the Universe's harvest Operator sets a Conversation Trigger on finished turns (PTG-A1)
- **Evaluation**: first matching row, top to bottom

| # | Condition | decide |
|---|---|---|
| 1 | the turn did not complete (it waits for an answer, failed or was canceled) | no |
| 2 | no person asked it at the top of a turn: a test, Trigger or console conversation turn | no |
| 3 | the turn asked no successful data question (SQ-I23) | no |
| 4 | otherwise | yes, by generation under the harvest Operator's model; record with the turn how worth asking its sentence is (`SCORE`, 1 to 5), whether it reads alone (`YES_NO`) and whether it names no one (`YES_NO`), once (PTG-C4) |

- **Also**:
  - the decision input is the turn's sentence with the query shapes of its data questions, never result rows
    (SQ-I26). A follow-up rewritten at harvest (SQ-I39) is decided the same way, once, when it is rewritten
  - the date phrases of a sentence rated 3 or more that reads alone and names no one are found by generation and
    recorded with the rating; re-dating them is counted, not judged (SQ-I27)
  - a result table that carries SQL and no error, and each SQL run that completed without error (a read-on of a later
    page is no attempt), counts as a successful data question; the examples are taken as the harvest Operator from the
    Starter Questions tools, and the rating is recorded together with the turn's query shapes and its count of
    successful data questions
  - a decision that fails records nothing, and the turn is no candidate; the answer is never touched
  - no deployment setting turns it on
- **Why**: harvest needs a reading of each sentence, and making it once as the turn ends costs one decision per question
  instead of a batch over a whole window that grows with it (SQ-I35). Date phrases are words, which only generation
  writes.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/resources/skills/starter_harvest.md`
- **Tests**: none
<!-- /generated -->

#### DN-I13 · A decision takes the shape of a request to Jev's API
- **Applies to**: every Decision Node, its Training Examples and what a decision answers
- **Rule**:
  - a decision is one decision input and one or more named questions; each question has a type from Jev's three
    (`CHOICE` · `YES_NO` · `SCORE`), instructions, and the options or levels its type needs
  - a Training Example's answer is written as a labelled Jev or Kev example writes it: the option's name, `true` or
    `false`, or the level's position from 0
  - several candidates judged the same way (tables for a question, items of a rubric) are several questions of one
    decision, not several Decision Nodes
- **Why**: Jev and its open reproduction Kev are what people who know decision models know; a decision in the same
  shape reads without a translation table, and a labelled set moves between Kev's training format and a Training Set
  as it is.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DN-I16 · A Version uses the Training Examples it names
- **Applies to**: Training Examples and the Version that uses them
- **Rule**: an example's body is stored once in the Universe; a Version names the examples it uses, and an example is
  matched across Versions by an identity that outlives edits: where it was taken from and which item for a sampled
  example, itself for one written by hand. A fork copies the names and not the bodies; a merge moves the names a Branch
  added, changed or removed. Editing an example that another Version also uses makes a new body for the editing Version
  and leaves the other's untouched; a body no Version uses any more is deleted. Examples are written only on a Branch
  that can be written (not on main, not on a frozen Branch).
- **Why**: a Branch that changes the Semantic Layer or the node prompt is the one whose answers are compared with Eval, so the answers it holds have to be its own and travel with it by Pull Request and revert. A Training Set
  can hold thousands of rows; copying them for every Version and every main commit would make the copy cost grow with
  the data, so only the names are copied.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecisionExampleVersionService#applyDiff` · `DecisionExampleVersionService#forkToScope` · `DecisionExampleVersionService#release` · `DecisionExampleVersionService#writable` · `DecisionTrainingSetService#writeVersion`
- **Tests**: `DecisionExampleVersionMigrationTest` · `DecisionExampleVersionTest` · `DecisionTrainingSetTest` · `DecisionTrainingToolsKeepEachStepsGateTest` · `TrainingExamplesByConditionTest`
<!-- /generated -->

## 4. Contracts

#### DN-C4 · Where Decision Training is read and written
- **Applies to**: reading Training Examples and writing them
- **Evaluation**: first matching row, top to bottom

| # | Condition | offer |
|---|---|---|
| 1 | it reads the Decision Nodes, the Training Set or one Training Example | a read tool |
| 2 | it picks or clears a Training Example's answer (DN-I3) | a confirmation card the person confirms |
| 3 | it writes a Training Example by hand **or** changes an example's decision input | nothing |
| 4 | otherwise | a write tool |

- **Also**:
  - row 4 covers sampling, excluding, using or removing examples, and writing a memo
  - The operator tools are the only door for rows 2–4 (UX-I20). Decision Training is also on the Agent screen, for a decision
    node, and there it only reads: it answers, excludes or removes no example. The node is the one being edited;
    Decision Training does not pick another.
  - The screen reads through the read tool the agent has: `ReadTraining` gives, beside the views shaped for the agent,
    the rows the screen's own requests give, for the same person on the same Version — the decision nodes with their
    choices and input fields, a page of the Training Set with its counts per answer, and one example. No tool reads
    them for the screen alone.
  - The Training Set is a Version's: reading it shows the Version in view (on the operator tools, the conversation's), and writing
    it asks for a writable Branch as the rest of a Version's values do.
  - Readers are those who read the Semantic Layer record. Examples and answers are written by those who write the
    Semantic Layer. A confirmation is judged by the confirming person's roles.
  - Examples are brought in by sampling: the agent names the node and how many per choice. No tool takes a decision
    input or an answer from the agent: an input the agent copies is not the one the node rendered, and an answer it passes
    is its own pick (DN-I3).
  - The agent proposes an answer only for an example that shows its reference (DN-I3); for the others the card proposes
    no pick, and the person picks.
  - Excluding, using or removing examples by a condition (source, the old Eval Case key, answer, status) writes only
    when the count the agent read for that condition still holds; otherwise it writes nothing and returns the count.
  - A decision input reaches the agent under the scope that reads the turn it came from (`trace.md`), and only when
    asked for.
  - The same tools are on the MCP operator surface, as every operator tool is (MSF-C2); none is an external API.
- **Why**: the person's part in a Training Set is the judgment: which answer. The reading behind it (a Training Set
  of thousands of rows) is what an agent reads and a screen only dumps (UX-I20), and excluding rows by hand fifty at a
  time does not scale. Answers stay a person's (DN-I3), so the agent raises a card for them. An example's decision
  input is the one the node rendered; one a person types or edits is not, so none is written by hand. A count read
  before a write by condition catches a Set that changed since it was read, or a condition copied wrong, before it
  changes thousands of rows.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecisionTrainingController` · `DecisionTrainingScreenView`
- **Tests**: `DecisionTrainingScreenViewsTest` · `DecisionTrainingToolsKeepEachStepsGateTest` · `McpPersonDecisionTest` · `PickTrainingExampleAnswersHandlerTest` · `TrainingExamplesByConditionTest`
<!-- /generated -->

#### DN-C7 · An analysis review is recorded on its turn only when a person confirms its card
- **When**: an analyst has told the agent what they saw in a finished turn's analysis answer
- **If all**:
  - the turn is a question a person asked at the top of a turn, and the requester may open it as the trace does (TR-C8)
  - a person is present to decide it, through the client (MSF-C8); not a turn nobody opened
- **Then**: raise a confirmation card (MSF-C16) holding the review as the analyst said it — a reaction to each place in
  the turn they were drawn to (agree, a different reason, disagree, or added by them), what they would have done instead
  and when, criterion candidates as pairs of a signal seen and the check it calls for, and — only when the analyst said
  so — whether the answer can be relied on; what they did not say stays empty; record it on the turn only when the person
  applies the card, as that person. A turn holds one review: confirming replaces the earlier one, and the card shows what
  it replaces
- **Otherwise**: nothing is recorded; a sub-run's review goes to its parent turn
- **Why**: analysts cannot say in advance how they judge an analysis — it is tacit — so the record has no fixed items. It
  keeps their words and the places in the turn those words point at, and criteria are drawn out of accumulated reviews
  afterwards; a fixed list made first would record only what it already names. A review the model recorded would be the
  model's judgment, not the analyst's (MSF-C16). A reaction with a different reason from the agent's is kept as said,
  because that difference is the signal. The operator tools read the turn, and a check query runs as the analyst.
- **See**: TR-C8 · MSF-C16

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `AnalysisReviewServiceTest` · `ConfirmCardApplyServiceTest` · `SubmitAnalysisReviewHandlerTest`
<!-- /generated -->

## 5. Intended asymmetries (false-positive guard)

#### DN-A3 · Sampling takes the decision input, not the prompt text
- **Applies to**: a turn's item sampled into a Training Set
- **Rule**: what is kept is the values that filled the prompt's variables, not the rendered prompt.
- **Why**: an example must stay usable for a prompt the turn never saw — a Branch's edit, or main after a prompt
  change.

<!-- generated: spec-links — do not edit -->
- **Code**: `DecisionTurnInputs#record`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- Decision Nodes other than LABEL_REVIEW, ANALYSIS_INTENT, STARTER_HARVEST, SCHEMA_LINKING (over Semantic Tables) and
  EXPRESSION_LINKING: choosing Semantic Columns in Schema Linking, Document search, Code Mapping, and the other places
  that use lexical search today.
- What uses a turn's analysis intent once recorded: choosing turns for analysis answer review. A type of analysis
  (cause, trend, …) comes back only with a review that checks by type.
- Collecting answers automatically from generated verdicts or Eval results.
- An endpoint that answers Jev's API from outside quvi-data: an external API is not exposed by default (UX-I3).
