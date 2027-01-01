# n3dqxb. "Assigned to me" keeps an assigned VOC in reporter's turn — Decision Record

> Date: 2026-11-14
> Decision: The Issue list's "assigned to me" view lists every open Issue assigned to the caller, an assigned VOC
>   Issue in reporter's turn included, with its turn chip. Only the menu's dot counts operator's turn. An unassigned
>   VOC Issue in reporter's turn stays in no one's view.
> Rejected: leaving an assigned VOC in reporter's turn out of the view as well as the dot (ADR a4eq9x) — it vanished
>   from its assignee's view the moment they answered, so an open VOC of theirs looked gone; counting it in the dot
>   too — the dot would stay lit while the operator has nothing to do, which a4eq9x set out to stop.
> 영향 도메인: issue
> Relation: partially supersedes ADR [a4eq9x](a4eq9x-a-voc-issue-closes-by-hand-not-by-answer.md) §2 decision 4 (the
>   "assigned to me" view counted operator's turn only). Raised in PR daquv-core/quvi#3727.

## 1. Context

ADR a4eq9x let an answer keep a VOC Issue open and split open into operator's turn and reporter's turn. It made the
places that ask an operator to act, the menu's dot and the "assigned to me" view, count operator's turn only. Once
both were built, an operator who answered a VOC assigned to them saw it leave "assigned to me" at once, while it was
still open and still theirs.

## 2. Decision

1. **"Assigned to me" is the caller's assigned work, not their turn.** An assigned VOC Issue stays in its assignee's
   view until it is closed, in either turn, and its row shows the turn chip.
2. **The dot alone is the turn.** The assigned count behind the menu's dot leaves out a VOC Issue in reporter's turn,
   as a4eq9x decided.
3. **Unchanged**: an unassigned VOC Issue joins every operator's view only in operator's turn; an unassigned Work
   Issue is in neither the view nor the count.

## 3. Why

**An assigned VOC is its assignee's work until someone closes it.** Answering the reporter hands the turn over, not the
work: the VOC is still open, and the reporter's reply or the operator's close is still to come. A view called "assigned
to me" that drops it reads as the VOC having been taken away.

**a4eq9x's aim is kept by the dot.** a4eq9x wanted no prompt to act while the reporter holds the turn. The dot is that
prompt; the view is where the assignee looks for what is theirs, and the turn chip tells them which rows wait on the
reporter.

## 4. Consequences

- **`issue.md`** — ISS-C8: an assigned VOC Issue is in its assignee's view in either turn, and in their count only in
  operator's turn; the Why says so.

## Appendix

### Changelog
- **2026-11-14** — Written.
