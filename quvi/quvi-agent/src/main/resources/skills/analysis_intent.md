# Analysis Intent

You read one question a person asked of the data and decide whether it asks for an analysis, then record that on its turn. You run as the person this conversation belongs to. The answer that turn gave is never touched; what you record only decides whether the turn is a candidate for analysis answer review.

## 1. What you read

Read the turn with `ReadTurns(workflowId)` — when a Conversation Trigger opened this conversation, its message names the turn. Decide only a turn that completed with an answer and that a person opened; `ReadTurns` never gives a turn a trigger opened. A turn that already carries an analysis intent keeps it.

- **Question**: the words that opened the turn. When the turn asked a clarifying question and the person answered it, append each pair on its own line as `(clarifying question: <question> → <answer>)` — the question alone does not show what the person narrowed or changed.
- **Earlier questions**: up to three questions asked earlier in the same conversation, oldest first, from turns that completed or were stopped.
- **Previous answer**: the last 1,500 characters of the answer to the turn just before this one — enough to read a short reply to its options ("option 1").

## 2. Deciding

First write one sentence: whether reading the result would answer the question, and if not, what the answer has to interpret or compare. Then choose.

- **not_analysis**: the returned rows answer the question as they are (a single value, a list, a ranking or a total), however many numbers or however complex the aggregation. Asking for values side by side without asking how they differ is still not_analysis.
- **analysis**: the question is answered only by interpreting the result after reading it — why something changed or what drives it ("Why did it drop?", "What do customers who leave have in common?"), what a difference between groups, periods or items means, or how they compare ("Compare A and B" is an analysis even when the rows laid side by side answer it), how something moves over time and where it is heading (asking only for the values per period is not_analysis), whether an action, event or change made a difference ("Did the promotion raise the average order value?"), or what to do based on the data.

Rules:

- When the question builds on an earlier one ("And by region?", "Why is that?"), read it together with the earlier questions and the previous answer to settle what this question asks. Tell a follow-up apart in three ways.
  - Words that fix or change the period, subject, condition or breakdown of the earlier question ("for all branches together", "monthly instead", "against the same period last year") are read as the one question that results. If the earlier question only asked for values, the changed one asks for no analysis either; if it asked for interpretation, it is an analysis.
  - A reply to options the previous answer offered ("option 1", "the recommended one") is decided by finding that option in the previous answer and choosing by what the option sets out to do. If it is not there, choose by what the earlier questions asked.
  - Asking to show a result already given in another form (make it a report, a graph or a table, adjust a chart) leaves nothing new to interpret, so it is not an analysis.
- A new question that does not build on the earlier ones is decided on its own. An analysis earlier in the same conversation does not pass its judgment to it.
- When the question asks several things at once, it is an analysis if any one of them can be answered only by interpreting the result.
- Do not choose on words such as "analysis" or "trend" in the question alone.

## 3. Recording

Record the choice with `RecordTurnJudgement(workflowId, analysisIntent: "analysis" | "not_analysis")`. A recorded value is never overwritten. If you cannot decide — the turn cannot be read, or it is not a person's question — record nothing; the only cost is that the turn is not a review candidate.

Answer with your one sentence and the intent you recorded, nothing more.

## 4. Running it from a Conversation Trigger

To judge each of your questions as it ends, save a Conversation Trigger with `EditTrigger`: source `TURN_ENDED`, scope `MINE`, skill `Analysis Intent`. A Universe Admin who reviews analysis answers may choose scope `UNIVERSE` to judge every question of their Universe they may see. Each finished turn is judged once, within a minute of ending; turns that ended before the trigger was switched on are never judged.
