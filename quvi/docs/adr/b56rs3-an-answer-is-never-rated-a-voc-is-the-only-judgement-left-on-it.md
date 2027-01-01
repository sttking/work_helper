# b56rs3. An answer is never rated — a VOC is the only judgement a user leaves on it — Decision Record

> Date: 2026-10-30
> Decision: No surface asks a user to rate an answer (thumbs up or down, stars, a scale, "was this helpful"), whatever
>   the count is for, and no setting opens one. A user who objects to an answer raises a VOC.
> Rejected: a thumbs up as a promotion signal — removed by ADR [0126](0126-feedback-ledger-and-policy-owns-promotion.md);
>   a rating kept only to count satisfaction, outside the signal ledger — what breaks is the sample, not what the
>   count feeds; closed by default and opened per deployment — the deployment that opens it is the one that reads the
>   number; a reason list on the thumbs down — labels the noise, does not enlarge the sample; stars or a five-point
>   scale — finer resolution of the same small, self-selected sample.
> 영향 도메인: voc

## 1. Context

An answer carried a thumbs up until ADR 0126 removed it with its promotion wiring: it was the one path that made
gold without a person, on a signal that cost its sender nothing. 0126 also judged asked signals in general (low
response, skewed responders, a pure burden on the user), but settled that judgement only as a qualification for
signals (SG-I7, SG-I16). That left a reading open: a rating that feeds no signal and only counts satisfaction looks
outside 0126. A rating of that shape was proposed again on 2026-10-30 — its own tables, out of the ledger, closed by
default per deployment. The argument that closes it was never in the spec, because it is not about what the count
feeds but about whether one deployment can produce a count worth reading.

## 2. Decision

1. **No asked rating on an answer, for any purpose.** Satisfaction, quality and signal are the same case.
2. **No setting opens one.** Not per deployment, not per grade.
3. **A VOC is the one judgement a user leaves on an answer** — a reason and content, answered by an operator. It
   routes work; it is not a measure, and VOC counts are not a quality metric (already out of scope in `voc.md`).
4. **Measuring user satisfaction by asking is outside the product.**

## 3. Why

**A rating is a poor signal everywhere; consumer products can afford it and a deployment cannot.** A thumbs
measures satisfaction, not correctness. The user asked because they did not know the answer, so they cannot tell a
right number from a plausible one, and the rating scores plausibility. It is pressed by a self-selected few. At
consumer scale a weak correlation survives averaging over tens of millions of samples pooled across every user —
the advantage is not signal quality but being able to afford a bad signal. Even there the thumb is not what models
learn from: preference training runs on paid pairwise annotation, which is the consumer side buying ground truth
rather than harvesting it. "Large products ask for thumbs" is therefore not evidence that thumbs work.

**A rating is a stated judgement from the person least able to make it; use is a fact.** Saving an answer's SQL,
building a report on it or re-asking the question says what someone did next, and it happens whether or not anyone
asks. A thumbs says what someone claims to think, from exactly the person who could not check the answer. A
behavioural fact can be read for what it is; a stated judgement from someone who cannot verify cannot be corrected
for by any amount of care in reading it.

**Objection is the more reliable polarity, so it is the one kept.** Noticing that a number is wrong is cheaper than
confirming that it is right: a user who knows last month's total spots a wrong one, but no user can confirm a figure
they asked for because they did not have it. A thumbs up asks for the expensive judgement and gets plausibility; a
thumbs down without content says something was off and not what. A VOC carries the cheap, reliable judgement with
the content an operator needs to act on it, and an operator answers it. That is why it is the one judgement left on
an answer, rather than one of two.

**A deployment cannot pool and cannot wait.** Tenant boundaries are contractual, so each deployment is its own
sample for good: a few hundred questions a day, a fraction of them rated, spread over departments and kinds of
question. The denominator does not grow with time or adoption. Accounts shared by a team make it worse — the unit
counted is an account, not a person, so "one rating per user" cannot be held and one person's mood stands for a
department.

**A number that cannot carry a decision is worse than none.** A count labelled satisfaction is read as quality and
acted on: compared across months, departments and releases. At this size its movements are noise, and nothing on
the screen says so.

**Off by default does not help.** A switch moves the problem to the deployment that turns it on, which is the one
that will read the number. And a switch is a way back: once it exists, opening it is a configuration question, not
a design one.

**What a deployment does produce is use.** Saving, reusing and re-asking accrue as people work (SG-I16), and an
objection reaches a person as a VOC. These are what the product records. Asking costs the user one more control on
every answer and returns them nothing.

**Whether an answer served the user is read from what happened next, not asked.** A good answer is a property of
what someone later did with it, so no moment during the turn holds that fact to be recorded. The working
alternative to a thumbs is an outcome attached back to the turn: was the result saved, does the report built on it
keep running. Survival beats adoption — a report still refreshed weeks later says more than a save. These events
are positive-only and self-selected, so they rank and never calibrate (SG-I17), and "useful" is not "correct": a
plausible wrong answer is saved as readily as a right one.

**Correctness cannot be harvested at a deployment's size; it is bought.** No signal a user leaves, asked or not,
tells a right answer from a plausible one at a few hundred questions a day. What does is a person stating what the
right result is — a Test Case — which yields few labels, each far more expensive and far cleaner than any rating.
A rating does not shorten that path; it adds a number beside it that looks like a shortcut.

## 4. Consequences

- **`voc.md`** — VOC-I14: no rating is asked on an answer and no setting opens one; a VOC is the only judgement a
  user leaves on it. Out of scope gains measuring satisfaction by asking.
- **`suggestion.md`** — unchanged. SG-I7 and SG-I16 keep asking out of signals; VOC-I14 covers the answer screen
  whatever the count is for.

## Appendix

### Changelog
- **2026-10-30** — Written.
- **2026-10-30** — Revised (same day). §3 gains the argument the first version left out: consumer preference
  training runs on paid annotation, not thumbs; a rating is a stated judgement while use is a fact; objection is
  the more reliable polarity, which is why a VOC is the one judgement kept; satisfaction is read from outcomes
  attached back to the turn; correctness is bought through Test Cases, not harvested. The decision is unchanged.
