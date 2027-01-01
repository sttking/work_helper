# w4c7bn. An interrupted workflow of an entry nobody watches is carried on, not cleaned up — Decision Record

> Date: 2026-11-17
> Decision: A workflow of an entry that carries on is submitted as a PENDING row in the commit that asks for it. When its
> owner dies, another instance takes it over and carries it on from the conversation saved at its last finished step, up
> to an age limit and twice. The first entry to carry on is the answer run of a Question (ISS-I11). Ended workflows are
> never reopened.
> Rejected: continuing a failed or orphan turn when the person's next utterance reads as a retry — it guesses from human
> words, fits no program caller and split the rules by channel (ADR 0173, which removed it); a heartbeat column — the
> last finished step already tells a dead owner from a live one; a new status for "interrupted" — it is an ACTIVE row
> whose owner is gone, and a status would have to be kept in step with that fact; keeping the in-memory queue as the only
> record of a submission — a restart drops what is queued and nothing records that it was asked.
> 영향 도메인: conversation · issue · config_binding

## 1. Context

A Question's answer commits, and QuviBot's run that turns it into Semantic Layer edits was queued in one in-memory worker
(ISS-I11). A restart or deploy dropped what was queued and interrupted what was running; the interrupted run left a
workflow row that the guard against running an answer twice counted as done. The person saw a closed Question with an
answer, no run, no Trace link and no comment saying why.

ADR 0082 had once opened exactly this: an error turn or an orphan turn continued from its last finished node, found by
the next utterance of the person. ADR 0173 removed it. Its ground was that deciding "is this a retry of the failed turn"
from words interprets human speech, fits no program caller, and split the rules by channel; what was lost was only the
saving of LLM calls. Its sweep (CV-I13) and the orphan cleanup (CV-A6) kept ending such workflows as ERROR.

That ground does not reach this entry. No person waits on the answer run, so there is no next utterance to read, and no
next turn to inherit the context: ending ERROR leaves the work undone with nobody to ask again.

## 2. Decision

1. **A workflow can be submitted.** The entry writes it PENDING, with the facts to run it again, in the commit of the
   change that asks for it. An instance claims it (PENDING → ACTIVE, conditionally, so one wins) and records itself as
   owner and the claim time as the start.
2. **Interruption is not a status.** An ACTIVE workflow whose owner is gone is interrupted; "gone" is CV-I13's test
   (the instance id is operator-set and the row is from before this process, or the last finished step is older than the
   lifetime). Another instance takes the workflow over (the owner moves, conditionally on being the gone one) and carries
   it on.
3. **Carrying on starts from the conversation saved at the last finished step.** The conversation is saved after each
   step, masked as the execution history is, and a save that fails fails the workflow. A workflow with nothing saved
   starts over. What was masked reads masked on the way back; that is accepted.
4. **Limits.** Not older than 2 hours since its last finished step and at most two carry-ons; otherwise it ends ERROR and
   the reason is left where the work was asked for. An operator can turn carrying on off; submissions are still claimed.
5. **Ended is ended.** COMPLETED, ERROR and CANCELED workflows are never carried on, and a workflow cut off by a shutdown
   stays ACTIVE instead of ending ERROR.
6. **The mechanism is shared; the entries opt in.** An entry carries on by providing how to run its workflow again. The
   answer run is the first. The NL2SQL entries and QuviBot's own turn are still only cleaned up (ADR 0173).

## 3. Why

- The need is durability for work nobody is watching; the shape that was removed was a guess made on someone's words, which
  is a different trigger. A system that finds its own interruption needs no guess.
- Everything needed was already stored: the row with its owner, the node saved at the end of each step, a way to tell a
  dead owner from a live one. What was missing was something that acts on it, and a submission that is not only in memory.
- A repeated step must change nothing a second time. The answer run's edit tools refuse a name that already exists, and
  its Branch is found again from what the person last edited from, so a step cut off midway is safe to run once more.
- Frameworks that keep checkpoints but leave recovery to the caller leave exactly this gap; the guarantee comes from the
  system noticing the interruption and acting.

## 4. Consequences

- **`conversation.md`** — CV-A9 holds the rule and PENDING joins the states; CV-I13 and CV-A6 point to it.
- **`issue.md`** — ISS-I11: the answer run survives a restart; when it cannot carry on the Question says why.
- **`config_binding.md`** — the four `quvi.workflow-resume.*` keys are code-only sweep parameters (CB-A4).
- ADR 0173's "an orphan turn is only cleaned up" no longer holds for an entry that carries on; everything else in it
  stands.

## Appendix

### Changelog
- **2026-11-17** — Written.
