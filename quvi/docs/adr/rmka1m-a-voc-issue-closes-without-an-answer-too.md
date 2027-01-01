# rmka1m. A VOC Issue closes without an answer too — Decision Record

> Date: 2026-12-04
> Decision: An operator may close an open VOC Issue by hand, Completed or Not planned, in either turn, with no answer
>   to the reporter, as any Issue closes. The reporter's screen shows a VOC closed with their last words unanswered as
>   closed without answer, not completed. A reporter's reply still reopens it.
> Rejected: keeping the close guard (ADR a4eq9x) — a VOC with nothing to say to its reporter (spam, a duplicate, a test
>   report) closed only by sending a formal answer, which reaches the reporter, cannot be edited and reads "answered";
>   allowing it only as Not planned, or only with a written reason or a separate spam/duplicate reason — a VOC is an
>   Issue, and no other Issue's close is narrowed this way; the remark a close already takes, kept among operators,
>   carries the reason when one is wanted; leaving the reporter's status at "awaiting answer" — it would say a reply is
>   coming when none is.
> 영향 도메인: voc, issue, ui_glossary
> Relation: partially supersedes ADR [a4eq9x](a4eq9x-a-voc-issue-closes-by-hand-not-by-answer.md) §2 decision 3 (closing
>   by hand needs the operator to have spoken last) and decision 5 (the reporter sees every closed VOC as completed).
>   Requested in issue daquv-core/quvi#3466.

## 1. Context

ADR a4eq9x separated answering from closing and kept one guard: a VOC Issue closed by hand only once the operator had
spoken last, so no reporter line was left unanswered by a close (VOC-I2). In operator's turn the only way to close was
"answer and close".

Operators then met VOCs with nothing to tell the reporter: spam, the same person reporting twice, a report left to try
the button. Each closed only after a formal answer ("we decided not to act on this"). The answer reached the reporter,
could not be edited, and their screen read "answered" (#3466).

## 2. Decision

1. **A VOC Issue closes as any Issue closes.** An operator closes an open one, Completed or Not planned, in either turn,
   with or without an answer. The remark a close takes stays a comment among operators (VOC-I17).
2. **The reporter is told it ended without an answer.** A closed VOC whose reporter's last words, or the VOC itself, got
   no answer reads "closed without answer" on their screen; one closed after an answer still reads completed. A new
   answer still shows first until seen.
3. **Unchanged**: a reporter's reply reopens a closed VOC Issue with no limit (VOC-C3, VOC-A4); an answer must have a
   body; only an operator closes a VOC Issue, and a merged Branch does not (VOC-I16, ISS-I6).

## 3. Why

**A VOC is an Issue.** a4eq9x kept the guard so that a VOC could not vanish unhandled. Closing is itself handling: an
operator who reads a VOC and closes it has decided, and the operators' timeline records who closed it and why. What the
guard actually forced was not handling but a message to the reporter, and for spam or a duplicate that message is noise
the reporter cannot be spared and the operator cannot take back.

**The reporter is not left waiting.** The harm VOC-I2 named was a reporter told nothing while their VOC left the list.
With its own status the reporter sees the VOC ended without an answer, and one reply brings it back to the operators'
queue, so a wrong close costs the reporter one line.

**No narrower scope.** Limiting it to Not planned, requiring a reason, or adding spam/duplicate reasons would each make
the VOC close differ from every other Issue close, for a case the existing remark already covers.

## 4. Consequences

- **`voc.md`** — VOC-I2 is removed (the ID stays empty). VOC-C10 drops the turn rows: an open VOC Issue closes, with or
  without an answer. VOC-C11 gains "closed without answer". VOC-C2 and VOC-I16 Why reworded.
- **`issue.md`** — ISS-C7 row 1 and its Why: a VOC Issue closes in either turn.
- **`ui_glossary.md`** — the Issue row: a VOC Issue is closed by an operator, not after a last answer.
