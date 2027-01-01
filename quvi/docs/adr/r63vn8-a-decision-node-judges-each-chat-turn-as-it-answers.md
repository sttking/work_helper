# r63vn8. A Decision Node judges each chat turn as it answers — Decision Record

> Date: 2026-12-02
> Decision: the Starter Question judgement moves out of the harvest. STARTER_HARVEST becomes an optional Decision Node
> that, like ANALYSIS_INTENT, rates each finished chat turn's sentence (how worth asking, reads alone, names no one) and
> records it with the turn. No reason is written. Harvest keeps only the duplicate check, rewriting and the verify run,
> reads the whole window every time, and makes no batched judgement call, so it carries no call limit and no waiting
> turns.
> Rejected: keeping the batched judgement and capping the new same-harvest comparison call — the cap only exists
> because the judgement is batched, and the batch is what hid same-harvest duplicates; a written one-line reason — no
> one used it to decide or to debug, and the trace of the call answers "why this rating"; a mechanical duplicate check
> alone — it misses the same question in other words and catches different questions that share words.
> 영향 도메인: starter_question, decision, pipeline

## 1. Context

The judgement of [yc96gh](yc96gh-a-person-approves-every-drawn-utterance-on-a-fresh-answer-and-every-decision-is-kept.md)
read a whole harvest window in one place. That shape kept adding machinery:

- One call over every sentence was cut off when long, so the judgement was split into batches, with a limit on calls per
  harvest and a queue of turns that waited for the next harvest (SQ-I44).
- Every judgement ran before any gate, so the duplicate check compared each sentence only with what existed before the
  harvest. Two sentences of one harvest that asked the same thing both became candidates (run issue #8469, finding 003).
  The fix proposed in #8488 called the judgement node again per sentence, which in turn needed a limit of its own.
- The one-line reason was shown on the review screen but used by no one: the person decides on the fresh answer, and
  when a rating has to be explained, QuviBot reads the trace of the call.

Other nodes that work after a turn (ANALYSIS_INTENT, LABEL_REVIEW) decide once per turn and need none of this: their
cost follows the questions asked.

## 2. Decision

- STARTER_HARVEST is a Decision Node (Classification). When a person's chat turn completes with a successful data
  question, it rates the sentence from 1 to 5 (`SCORE`), and answers whether it reads alone and whether it names no one
  (`YES_NO`), and records that with the turn (DN-I21). Date phrases of a sentence rated high enough come from
  generation (DN-I2). It is optional, since it adds one model call per question.
- No reason is written (SQ-I35).
- Harvest reads the whole window every time, counts askers from the turns, and takes rated sentences through the
  duplicate check and the verify run (SQ-I37, SQ-I42). The pool of the duplicate check includes the candidates the same
  harvest has already added (SQ-I36).
- The batched judgement, its call limit and its waiting turns are gone (SQ-I44 is left empty).
- The judgement runs at any hour; the rest of harvest keeps its window (SQ-A7).

## 3. Why

- **Cost follows questions, not windows.** A decision per turn costs what ANALYSIS_INTENT costs; on a self-served model
  with a Decision Head it is one forward pass. A batch over the window grew with the window and needed a limit, and a
  limit needed a queue.
- **Judging as turns arrive removes the same-harvest blind spot at its source.** The duplicate check runs at harvest on
  sentences already rated, against a pool that grows as the harvest adds candidates.
- **People's decisions become training data directly.** Operator examples, review checks and the marks on left-out
  sentences are labels for a Training Set, instead of examples pasted into a prompt.
- **Nothing reads the reason.** Dropping it is what lets the judgement be a decision with a fixed set of answers.

## 4. Consequences

- **`starter_question.md`** — Vocabulary: harvest, judge, ledger change. SQ-I25, SQ-I29, SQ-I31, SQ-I33, SQ-I34,
  SQ-I35, SQ-I36, SQ-I37, SQ-I38, SQ-I41, SQ-I42, SQ-I43, SQ-C6 and §6 change; SQ-I44 is deleted and its ID stays
  empty; SQ-A7 is new. Open questions: which decisions are Training Examples of the judgement (SQ-I35); what compares
  by meaning (SQ-I36).
- **`decision.md`** — STARTER_HARVEST is a fifth Decision Node and a Classification one; DN-I21 is new; §6 lists it.
- **`pipeline.md`** — STARTER_HARVEST is optional and works after a turn, like ANALYSIS_INTENT.
- **`ui_glossary.md`** — the Decision Node and Classification rows name STARTER_HARVEST.

## Appendix

### Changelog
- **2026-12-02** — Written.
