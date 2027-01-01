# a4eq9x. A VOC Issue closes by hand, not by an answer — Decision Record

⚠️ **Partially superseded by ADR [n3dqxb](n3dqxb-assigned-to-me-keeps-an-assigned-voc-in-reporters-turn.md)** (2026-11-14) — §2
decision 4, the "assigned to me" view part: an assigned VOC Issue stays in its assignee's view in reporter's turn too.
The rest stays in force, the menu's dot counting operator's turn only included.

⚠️ **Partially superseded by ADR [rmka1m](rmka1m-a-voc-issue-closes-without-an-answer-too.md)** (2026-12-04) — §2
decision 3 (closing by hand needs the operator to have spoken last) and decision 5 (every closed VOC reads completed to
the reporter): an operator closes a VOC Issue in either turn, and one closed with the reporter's last words unanswered
reads "closed without answer". The rest stays in force: an answer does not close, the turn is the last speaker, a reply
reopens.

> Date: 2026-11-08
> Decision: Answering the reporter no longer closes a VOC Issue. An operator closes it (Completed or Not planned),
>   by hand or together with an answer, and only once the operator has spoken last. Within open, the turn is the last
>   speaker: operator's turn (no answer yet, or the reporter spoke last) or reporter's turn (the operator spoke last).
>   The menu's dot and the "assigned to me" view count operator's turn only. The reporter sees a closed VOC as
>   completed. A reporter's reply still reopens a closed one.
> Rejected: keeping "an answer closes it" (ADR sdzyiv) — a clarifying question closes the VOC as Completed and drops
>   it from the open list while the operator waits for the answer; closing after any answer, as the request first
>   proposed — a reporter's follow-up nobody answered could be closed away, the one way a VOC vanishes unhandled;
>   choosing "ask" or "answer (close)" at send time (ADR 0148) — the sender cannot know on sending that it is the last
>   word; a turn column on the Issue — the turn is already the order of answer and reply lines on the timeline.
> 영향 도메인: voc, issue, ui_glossary
> Relation: partially supersedes ADR [sdzyiv](sdzyiv-a-voc-is-an-issue-of-kind-voc.md) §2 decision 3 (an open VOC
>   Issue is the operator's turn and an answer closes it). Requested in issue daquv-core/quvi#2950.

## 1. Context

ADR sdzyiv made a VOC an Issue of kind VOC and let open and closed carry ADR 0148's turn: open meant an operator must
answer, and answering the reporter closed it. A plain close was rejected so that no VOC could leave the list unanswered.

A deployment that uses Issues for its own work as well asked to separate answering from completing (#2950). A VOC often
cannot be judged from its content alone, so the operator asks the reporter first. Under sdzyiv that question closed the
VOC as Completed: the list said the work was done while the operator was waiting for an answer, and a VOC waiting on the
reporter could not be told from a finished one. Work Issues already work the other way: comments never close them, and a
person closes them.

## 2. Decision

1. **An answer does not change a VOC Issue's state.** Questions and final answers go through the same box, any number of
   times.
2. **An operator closes it, Completed or Not planned**, either by hand or with the answer that ends it ("answer and
   complete", one step, as before).
3. **Closing by hand needs the operator to have spoken last.** While nobody has answered, or the reporter spoke after the
   last answer, only "answer and complete" closes it.
4. **Within open, the turn is the last speaker** on the VOC Issue's timeline, answer or reply: operator's turn or
   reporter's turn. The list shows it and can filter by it. The menu's dot and the "assigned to me" view count only
   operator's turn, so a VOC waiting on its reporter does not keep the dot lit.
5. **The reporter sees completed**: a closed VOC shows as completed on the reporter's screen. A new answer still shows
   first until it is seen.
6. **Unchanged**: a reply reopens a closed VOC Issue with no limit (VOC-A4); only the answer reaches the reporter
   (VOC-I17); a merged Branch does not close a VOC Issue (ISS-I6); QuviBot neither answers the reporter nor closes.

## 3. Why

**sdzyiv bound two things that come apart.** "The operator's turn ended" and "the work is done" are the same act only when
the answer is final. A question ends the turn without ending the work, and sdzyiv recorded it as done. The turn is still
derived without anyone choosing it, now from the last speaker, as in ADR 0148.

**sdzyiv's objection to an open answered VOC is met by counting the turn, not the state.** It rejected a never-closing VOC
because "open" would stop meaning "an operator must act" in the one list operators work. Here completion still exists, and
the places that ask an operator to act (the dot, "assigned to me") count operator's turn only. The open list holds both
turns, each marked, the way an open Work Issue may be waiting on someone else.

**ADR 0148's objection to choosing at send time still holds, and this does not reintroduce it.** Nothing is chosen on
sending a plain answer. Completing is a separate act taken when the operator judges the matter closed, and a wrong close
is undone by the reporter's next reply.

**The close guard keeps VOC-I2's intent at its tightest.** Allowing a close after any answer would let an operator close a
VOC whose last line is the reporter's unanswered follow-up. Requiring the operator to have spoken last means no reporter
line is ever left unanswered by a close.

**The turn is read from the timeline, not stored on the Issue.** Answer and reply lines are already the Conversation, in
order; a turn column would be a second copy written in the same places. The reporter-side record keeps its own times for
the reporter's screen; both are written in the same transaction.

## 4. Consequences

- **`voc.md`** — §1 and §2: states operator's turn, reporter's turn and completed replace "answered"; the answer action no
  longer closes. VOC-I16 (open VOC Issue's turn is the last speaker; it closes only by an operator once the operator spoke
  last), VOC-I2 (no completed VOC without an answer after the reporter's last line), VOC-C2 (answer, optionally complete)
  reworded. New VOC-C10 (closing a VOC Issue) and VOC-C11 (the reporter's status of a VOC). Open question on VOCs waiting
  long on the reporter.
- **`issue.md`** — action "answer the reporter" no longer closes; ISS-C3 gains the turn filter; ISS-C7 row 1 rejects a
  close only during operator's turn; ISS-C8 counts operator's turn only; ISS-I6 and ISS-I12 Why reworded.
- **`ui_glossary.md`** — the Issue row: a VOC Issue is closed by a person, not by the answer.

## Appendix

### Changelog
- **2026-11-08** — Written.
