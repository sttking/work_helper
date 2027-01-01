# c8fdlm. ANALYSIS_INTENT reads the previous answer and a follow-up takes the intent of the question it changes — Decision Record

> Date: 2026-11-29
> Decision: Generation and Provider Decision read the end of the answer just before the question as well as the earlier questions. A follow-up that changes the earlier question is decided as the question that results; a reply to offered options is decided by the option it picks; a change of form is `not_analysis`; a new question inherits nothing.
> Rejected: inherit the earlier intent on every follow-up — every follow-up of an analysis becomes one, though a conversation moves between analyses and plain lookups; group turns by conversation instead of by turn — the same reason, one conversation holds several intents; feed the answer to the Decision Head too — its prompt would no longer be the one a trained head learned, and the head already continues its own earlier exchanges.
> 영향 도메인: decision

## 1. Context

ANALYSIS_INTENT decided each finished question from the question and up to three earlier questions, under the rule that
a follow-up "does not inherit" the earlier intent. On replayed conversations two failures repeated:

- A reply to options the previous answer offered ("option 1", "as recommended") was decided without the options: the
  questions hold nothing that says what option 1 is, so the pick was a guess and similar replies got different intents.
- Follow-ups of the same kind got different intents: a correction that only changed the subject of a lookup was picked
  as an analysis while the lookup it corrected was not, and "make it a report" and "make it a graph" after an analysis
  landed on opposite sides.

## 2. Decision

- Generation and Provider Decision take one more input, the last 1,500 characters of the answer to the turn just before
  the question; the end is kept because offered options and next steps stand at the end of an answer.
- The node's prompt tells three kinds of follow-up apart: a change of period, subject, condition or breakdown is the one
  resulting question; a reply to offered options is the option it picks; a request to show a given result in another
  form is not an analysis. A question that does not build on the earlier ones is decided on its own.
- The Decision Head's prompt stays the question alone (DN-I19). The prompt text changes, so a trained head rests until it
  is trained again on the new prompt.

## 3. Why

The review this intent feeds is about follow-up analysis within a conversation, and a conversation changes topic: a
person analyses, asks a plain lookup, then analyses again. Neither "inherit always" nor "inherit never" fits that; the
intent belongs to the question a follow-up changes, and only the previous answer can say what a reply to options picks.
1,500 characters bound the cost of a call that runs after every question.

## 4. Consequences

- **`decision.md`** — DN-I12 reads the previous answer and states the three follow-up kinds; the decision input in
  Vocabulary names it; DN-I19 and DN-I20 say the head does not read it and Provider Decision does.

## Appendix

### Changelog
- **2026-11-29** — Written.
