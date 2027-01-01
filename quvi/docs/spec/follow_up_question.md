# Follow-up Question (suggestions after an answer) — Business Intent

> ID prefix: FQ
> Related: `starter_question.md` · `chat_workspace.md` (the screen, personal screen settings) ·
>   `agent.md` (Node LLM override) · `display_masking.md` · `suggestion.md`

## 1. Purpose / Why

After an answer a person usually asks one step further: the top few, another period or region, another Measure.
Retyping it is as heavy as the first question, and so is not knowing what gets an answer. This domain **offers a
few next questions drawn from the answer, turning the next step into a choice.** Choosing one asks it; a sentence
the person wants to adjust can be taken to edit before it is asked.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| shown | Offered for the latest answer. |
| off | Turned off in personal screen settings. |

### Actions

| Action | Meaning |
|---|---|
| show | Offer them for the latest answer. |
| clear | Remove them when a new question is sent. |
| send | Submit one as the person's question. |
| draft | Give one to the person to edit; it is asked only when the person sends it. |

- **Follow-up question**: a whole next-question sentence after one answer; chosen, it is asked as is.

## 3. Invariants

#### FQ-I1 · Only for the latest answer
- **Applies to**: shown follow-up questions
- **Rule**: show them for the most recent answer only; clear them when a new question is sent. None stay for
  older answers.
- **Why**: a past answer's suggestions do not fit the result in front of the person, and tying them to their answer
  says which answer they came from.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FQ-I2 · A follow-up question is shown whole, never truncated
- **Applies to**: shown follow-up questions
- **Rule**: each shows its whole sentence.
- **Why**: data questions are long; truncated, one chooses not knowing what is asked.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FQ-I3 · A sent follow-up question is indistinguishable from a typed one
- **Applies to**: send
- **Rule**: same path and same conversation record as a question the person typed.
- **Why**: another path gives that turn alone its own tracking, reproduction and evaluation rules.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FQ-I4 · Draft hands the sentence over for editing and never sends
- **Applies to**: draft
- **Rule**: give the person the sentence to edit; never send it.
- **Why**: a common next step is "same question, other condition"; with send alone, changing one period means
  retyping the sentence.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FQ-I5 · Nothing depends on a shortcut
- **Applies to**: send, draft
- **Rule**: each works on every device the chat runs on, phones included; a shortcut may be added, never as the
  only way.
- **Why**: people here do not look for shortcuts, and phones have none.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FQ-I6 · No follow-up question, nothing shown
- **When**: the latest answer is on screen
- **If all**:
  - it has no follow-up question
- **Then**: show nothing for them, and report no failure
- **Otherwise**: show them (FQ-I1)
- **Why**: they are a side dish; their absence must not block the conversation or look like failure.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FQ-I8 · At most three per answer
- **Applies to**: one answer's follow-up questions
- **Rule**: no more than three.
- **Why**: more than that turns choosing into reading.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FQ-I9 · The agent makes them once, after a completed answer, within a bounded wait
- **When**: a turn of the agent's conversation ends
- **If all**:
  - the turn completed with an answer, not stopped, failed or waiting on a question to the person
  - the deployment has not turned follow-up questions off
- **Then**: show follow-up questions with the answer to the person the answer is shown to, made by asking the
  conversation's model once — in a conversation Claude Code or Codex runs, the registered model that would answer it
  on the self-run loop, and none are made where no model is registered — with the last question, the answer and, for
  wording alone, a few recent messages that same person typed in the conversation, for at most three sentences (FQ-I8,
  FQ-C1) in the person's language, within a bounded wait. Those messages lend tone, sentence endings, length and
  punctuation, never a topic; what the app wrote, a summary of the conversation, spoken requests and another
  participant's words are not among them, and with none the sentences are made without
- **Otherwise**: make none
- **See**: FQ-I6 · FQ-I8 · FQ-C1
- **Why**: a person is offered them whatever runs the conversation. The agent has its conversation's model at hand, so the
  open question below is settled for it this way; Claude Code and Codex would put the asking into their own record, so
  it is asked beside them. A chosen sentence is sent as the person's own (FQ-I3), so it should read as they write.
  Whatever runs the conversation, they are made in the background and show after the turn has
  ended. One try within a bounded wait keeps them a side dish: late, failing or empty, the answer stands without them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/FollowUpQuestions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/OrchestratorBridge.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### FQ-C1 · The list
- **Applies to**: one answer's follow-up questions
- **Rule**: 0 to 3 sentences (FQ-I8); sentences only, no references (SQL, identifiers), since the sentence
  becomes the question (FQ-I3).
- **Why**: what is sent is what was read.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FQ-C2 · Send
- **When**: a person chooses a follow-up question
- **If all**:
  - no answer is awaited
- **Then**: send it as the question on its own, never merged with text the person was typing
- **Otherwise**: nothing is sent; it cannot be chosen while an answer is awaited
- **Why**: the chosen sentence is the question.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FQ-C5 · Personal screen setting
- **Applies to**: one person's screen
- **If all**:
  - the person turned follow-up questions off
- **Then**: show none in any conversation, as in FQ-I6, those already shown included, from the moment it is turned off
- **Otherwise**: show per FQ-I1
- **Why**: whether to see them is each person's choice. They carry no control that removes them, so the person says it
  in conversation, and one still standing after that would look like the wish was not heard.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatSurface` · `quvi-web/frontend/src/session/SessionScreen.tsx`
- **Tests**: none
<!-- /generated -->

#### FQ-C6 · A sent question takes their place
- **When**: a question is sent while they are shown, chosen or typed
- **If all**:
  - the conversation takes the question
- **Then**: clear them as the question comes to stand where they stood; their going moves nothing
- **Otherwise**: they stay, or stand again when the send fails
- **Why**: going later than the question comes, they pull the conversation up and then down again while it is read.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/FollowUps.tsx` · `quvi-web/frontend/src/session/SessionScreen.tsx`
- **Tests**: none
<!-- /generated -->

#### FQ-C7 · Coming late, they disturb nothing
- **When**: they come after the answer has ended
- **If all**:
  - no further question has been sent
- **Then**: show them right under the answer, in room the end of the conversation always has: no text, message box or
  caret moves, and for a moment they take no press
- **Otherwise**: never show them, not even for an instant
- **See**: FQ-I6 · FQ-I9
- **Why**: they take seconds to make, and by then the person is reading or writing. The room is the same whether they
  come or not, so one who gets none sees no gap left for them, and a hand on its way elsewhere sends nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/FollowUps.tsx` · `quvi-web/frontend/src/session/SessionScreen.tsx` · `quvi-web/frontend/src/session/chat/messages.css`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### FQ-A1 · A follow-up question is asked when chosen; a Starter Question is only handed over for editing
- **Applies to**: the two suggestions
- **Rule**: a chosen follow-up question is submitted at once as the person's question (FQ-I3), and draft is also
  offered; choosing a Starter Question only gives its sentence to the person to edit, never sends it (SQ-A1).
- **Why**: a follow-up question comes from the last answer, where "same question, other condition" is common; a
  Starter Question is a first question an operator who knows the Universe picked to get answers.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Empty-conversation suggestions**: `starter_question.md`.
- **Learning from what people choose, or reordering by it.**
- **Per-person or per-team personalization of what is suggested.** Only the wording follows the person (FQ-I9).
- **Keeping past follow-up questions**: unchosen ones are not recorded; chosen ones stay as questions (FQ-I3).
- **Suggestion**: another domain; it proposes definitions to operators.

## Appendix

### Open questions

- **Is follow-up question generation built for a conversation other than the agent's, and with which model?** Undecided (the agent's
  conversation makes them per FQ-I9): until it is, nothing fills the list
  and none are shown (FQ-I6). A follow-up question has to come fast and read the conversation's context, so it
  needs a fast model; the main deployments are on-premise, where LLM capacity is limited and such a model may not
  exist. If it is built:
  - it runs apart from the answer and never delays it or makes it fail; late or failing, it ends with none and is
    not retried;
  - the Node's LLM override picks its model, else the model the data agent answers with. On the data agent's model it comes last and is
    skipped when concurrent generations are at a cap (does the cap apply to a separate model too?);
  - it discards a sentence that holds a name not confirmed in the Semantic Layer that person can reach (the physical
    name of a semantic table or semantic column counts as confirmed);
  - a masked value never surfaces in a sentence;
  - what it reads on the data agent's model is open: the history as is hits the prompt cache, cheap but long; a
    question-and-answer summary is short, no cache, and a small model (small context window) needs the summary.
- **Screen wording.** The setting reads "추천 질의"/"Suggested questions", the name a screen reader
  says for them "이어서 물어보기"/"Ask next"; nothing is written above them. Product vocabulary in `ui_glossary.md` like
  Starter Question, or screen-frame common wording?
- **Count choices?** Usefulness shows only in how often they are chosen; marking it in the conversation record collides with
  FQ-I3. Count outside the record, or narrow FQ-I3?
